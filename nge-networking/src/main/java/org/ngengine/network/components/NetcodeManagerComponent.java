package org.ngengine.network.components;

import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.ngengine.components.AbstractComponent;
import org.ngengine.components.Component;
import org.ngengine.components.ComponentManager;
import org.ngengine.components.actions.ComponentActionHandler;
import org.ngengine.components.actions.ComponentActionOrigin;
import org.ngengine.components.fragments.LogicFragment;
import org.ngengine.config.RelayList;
import org.ngengine.network.Lobby;
import org.ngengine.network.LobbyCursor;
import org.ngengine.network.LobbyManager;
import org.ngengine.network.P2PConnection;
import org.ngengine.network.RemotePeer;
import org.ngengine.nostr4j.keypair.NostrKeyPair;
import org.ngengine.nostr4j.keypair.NostrPublicKey;
import org.ngengine.nostr4j.signer.NostrKeyPairSigner;
import org.ngengine.nostr4j.signer.NostrSigner;
import org.ngengine.player.Player;
import org.ngengine.player.PlayerManagerComponent;
import org.ngengine.runner.Runner;

import com.jme3.network.ConnectionListener;
import com.jme3.network.HostedConnection;
import com.jme3.network.Message;
import com.jme3.network.MessageListener;

import jakarta.annotation.Nullable;

/**
 * Main tiled networking component.
 *
 * <p>Owns lobby/session lifecycle, peer discovery, typed message transport and
 * bridges inbound action envelopes into the action runtime.
 */
public class NetcodeManagerComponent extends AbstractComponent implements LogicFragment {
    private static final Logger log = Logger.getLogger(NetcodeManagerComponent.class.getName());
    private static final int MAX_RECENT_DESPAWNS = 4096;
    private static final long RECENT_DESPAWN_NANOS = Duration.ofSeconds(30).toNanos();
    private static final class DespawnTarget {
        private final BigInteger networkId;
        private final String componentId;

        private DespawnTarget(BigInteger networkId, String componentId) {
            this.networkId = networkId;
            this.componentId = componentId;
        }

        public BigInteger networkId() { return networkId; }
        public String componentId() { return componentId; }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof DespawnTarget)) return false;
            DespawnTarget that = (DespawnTarget) other;
            return java.util.Objects.equals(networkId, that.networkId)
                && java.util.Objects.equals(componentId, that.componentId);
        }

        @Override
        public int hashCode() {
            int result = 0;
            result = 31 * result + java.util.Objects.hashCode(networkId);
            result = 31 * result + java.util.Objects.hashCode(componentId);
            return result;
        }

        @Override
        public String toString() {
            return "DespawnTarget[networkId=" + networkId
                + ", componentId=" + componentId
                + "]";
        }
    }

    private @Nullable NostrSigner signer;
    private @Nullable String turnServer;
    private Duration p2pAttemptTimeout = P2PConnection.DEFAULT_P2P_ATTEMPT_TIMEOUT;
    private LobbyManager lobbyManager;
    private P2PConnection connection;
    private long connectionGeneration;
    private Lobby connectedLobby;
    

    private final ArrayDeque<InboundMessage> inboundMessages = new ArrayDeque<>();
    private final Map<RemotePeer, long[]> inboundPeerUsage = new IdentityHashMap<>();
    private long inboundBytes;
    private final Map<NetcodeFragment, RegisteredHandler> registeredActionHandlers = new HashMap<>();
    private final Map<Class<? extends Message>, CopyOnWriteArrayList<NetworkMessageHandler<? extends Message>>>
        registeredMessageHandlers = new ConcurrentHashMap<>();
    private final List<NetcodeFragment> orphanLifecycleHandlers = new ArrayList<>();
    private final Map<DespawnTarget, Long> recentReservedDespawns = new LinkedHashMap<>();
    private final List<NetcodeFragment> pendingDespawnHandlers = new ArrayList<>();
    private final @Nullable NetcodeSpawner spawner;
    private final AtomicLong localReservedCounter = new AtomicLong();
    private final AtomicLong localPersistentCounter = new AtomicLong();
    

    private List<RemotePeer> connectedPeers = new ArrayList<>();
    private List<RemotePeer> connectedPeersRO = Collections.unmodifiableList(connectedPeers);
    private long connectedPeerSetVersion;
    private @Nullable NostrSigner cachedLocalPeerSigner;
    private @Nullable NostrPublicKey cachedLocalPeerPublicKey;
    private boolean cachedLocalPeerPublicKeyResolved;
    private long cachedKnownPeerSetVersion = -1;
    private @Nullable NostrPublicKey cachedKnownPeerLocalPublicKey;
    private @Nullable Set<NostrPublicKey> cachedKnownPeerPublicKeys;
    private @Nullable List<NostrPublicKey> cachedSortedKnownPeerPublicKeys;
    private final Map<BigInteger, NostrPublicKey> cachedActiveOwners = new HashMap<>();
    private long orphanLifecycleTopologyVersion = Long.MIN_VALUE;
    private boolean orphanLifecycleDirty;
    private boolean hasPendingOrphans;
    private Duration networkOrphanGracePeriod = NetcodeFragment.DEFAULT_ORPHAN_GRACE_PERIOD;

    public void registerActionHandler(NetcodeFragment handler) {
        if (wasReservedTargetDespawned(handler.getNetworkId(), handler.getComponentId(), System.nanoTime())) {
            unregisterActionHandler(handler);
            if (!pendingDespawnHandlers.contains(handler)) pendingDespawnHandlers.add(handler);
            return;
        }
        if (!registeredActionHandlers.containsKey(handler)) {
            registeredActionHandlers.put(handler, new RegisteredHandler(handler));
            orphanLifecycleDirty = true;
        }
    }

    public void unregisterActionHandler(NetcodeFragment handler) {
        if (registeredActionHandlers.remove(handler) != null) {
            cachedActiveOwners.remove(handler.getNetworkId());
            orphanLifecycleDirty = true;
        }
    }

    /**
     * Registers a typed message handler that runs on the application logic
     * thread. This transport is intended for game/session messages that do not
     * represent a replicated component and therefore need no component ID,
     * network ID, snapshot lifecycle or authority assignment.
     */
    public <T extends Message> void registerMessageHandler(
        Class<T> messageType,
        NetworkMessageHandler<T> handler
    ) {
        Objects.requireNonNull(messageType, "messageType");
        Objects.requireNonNull(handler, "handler");
        registeredMessageHandlers
            .computeIfAbsent(messageType, ignored -> new CopyOnWriteArrayList<>())
            .addIfAbsent(handler);
    }

    /** Unregisters a handler previously added with {@link #registerMessageHandler}. */
    public <T extends Message> void unregisterMessageHandler(
        Class<T> messageType,
        NetworkMessageHandler<T> handler
    ) {
        if (messageType == null || handler == null) {
            return;
        }
        CopyOnWriteArrayList<NetworkMessageHandler<? extends Message>> handlers =
            registeredMessageHandlers.get(messageType);
        if (handlers == null) {
            return;
        }
        handlers.remove(handler);
        if (handlers.isEmpty()) {
            registeredMessageHandlers.remove(messageType, handlers);
        }
    }

    private static final class RegisteredHandler {
        public long lastSnapshotNanos = Long.MIN_VALUE;
        public final long snapshotIntervalNanos;
        public long authorityTopologyVersion = Long.MIN_VALUE;
        public long orphanedSinceNanos = Long.MIN_VALUE;
        public boolean authorityInitialized;
        public boolean orphanNotified;
        public @Nullable NostrPublicKey lastAuthorityOwner;
        public @Nullable NostrPublicKey orphanedOwner;

        private RegisteredHandler(NetcodeFragment handler) {
            snapshotIntervalNanos = handler.getNetworkBehavior().getSnapshotInterval().toNanos();
        }
    }

   

    private static final class InboundMessage {
        private final RemotePeer fromPeer;
        private final Message message;
        private final P2PConnection.InboundReservation reservation;
        private final int bytes;

        InboundMessage(RemotePeer fromPeer, Message message) {
            this(fromPeer, message, null, 0);
        }

        InboundMessage(RemotePeer fromPeer, Message message, P2PConnection.InboundReservation reservation, int bytes) {
            this.fromPeer = fromPeer;
            this.message = message;
            this.reservation = reservation;
            this.bytes = bytes;
        }

    

        RemotePeer getFromPeer() {
            return fromPeer;
        }

        Message getMessage() {
            return message;
        }
    }

    private final MessageListener<HostedConnection> messageListener = new MessageListener<HostedConnection>() {
        @Override
        public void messageReceived(HostedConnection conn, Message message) {
            if(!(conn instanceof RemotePeer)){
                throw new IllegalStateException("Expected RemotePeer connection, got " + conn.getClass().getName());
            }
            RemotePeer remotePeer = (RemotePeer) conn;
            P2PConnection source = remotePeer.getServer() instanceof P2PConnection ? (P2PConnection) remotePeer.getServer() : null;
            if (source == null || source != connection || !source.isCurrentPeer(remotePeer)) return;
            P2PConnection.InboundReservation reservation = source.retainInboundMessage(remotePeer, message);
            if (reservation == null) return;
            boolean accepted;
            synchronized (inboundMessages) {
                long[] usage = inboundPeerUsage.get(remotePeer);
                if (usage == null) usage = new long[2];
                int bytes = reservation.getResourceBytes();
                accepted = inboundMessages.size() < P2PConnection.MAX_INBOUND_COUNT
                    && usage[0] < P2PConnection.MAX_PEER_INBOUND_COUNT
                    && bytes <= P2PConnection.MAX_INBOUND_BYTES - inboundBytes
                    && bytes <= P2PConnection.MAX_PEER_INBOUND_BYTES - usage[1];
                if (accepted) {
                    // Removal must use this admission snapshot, even if a shared lease grows concurrently.
                    inboundMessages.add(new InboundMessage(remotePeer, message, reservation, bytes));
                    usage[0]++;
                    usage[1] += bytes;
                    inboundBytes += bytes;
                    inboundPeerUsage.put(remotePeer, usage);
                }
            }
            if (!accepted) {
                reservation.close();
                if (message.isReliable()) source.failInboundPeer(remotePeer, "Reliable netcode capacity exhausted");
            }
        }
    };

    private final ConnectionListener connectionListener = new ConnectionListener() {
        @Override
        public void connectionAdded(com.jme3.network.Server server, HostedConnection conn) {
            if(!(conn instanceof RemotePeer)){
                throw new IllegalStateException("Expected RemotePeer connection, got " + conn.getClass().getName());
            }
            RemotePeer remotePeer = (RemotePeer) conn;
            connectedPeers.add(remotePeer);
            invalidateKnownPeerPublicKeys();
            String pub = remotePeer.getRemotePeer() != null && remotePeer.getRemotePeer().getPubkey() != null
                ? remotePeer.getRemotePeer().getPubkey().asHex()
                : "unknown";
            log.info("Netcode peer connected: " + pub);
        }

        @Override
        public void connectionRemoved(com.jme3.network.Server server, HostedConnection conn) {
            if(!(conn instanceof RemotePeer)){
                throw new IllegalStateException("Expected RemotePeer connection, got " + conn.getClass().getName());
            }
            RemotePeer remotePeer = (RemotePeer) conn;
            connectedPeers.remove(remotePeer);
            synchronized (inboundMessages) {
                Iterator<InboundMessage> queued = inboundMessages.iterator();
                while (queued.hasNext()) {
                    InboundMessage inbound = queued.next();
                    if (inbound.fromPeer == remotePeer) {
                        queued.remove();
                        inboundBytes -= inbound.bytes;
                        if (inbound.reservation != null) inbound.reservation.close();
                    }
                }
                inboundPeerUsage.remove(remotePeer);
            }
            invalidateKnownPeerPublicKeys();
            String pub = remotePeer.getRemotePeer() != null && remotePeer.getRemotePeer().getPubkey() != null
                ? remotePeer.getRemotePeer().getPubkey().asHex()
                : "unknown";
            log.info("Netcode peer disconnected: " + pub);
        }
    };


    public NetcodeManagerComponent() {
        this(null, null);
    }

    public NetcodeManagerComponent(@Nullable NetcodeSpawner spawner) {
        this(spawner, null);
    }

    public NetcodeManagerComponent(
        @Nullable NetcodeSpawner spawner,
        @Nullable NostrSigner signer
    ) {
        this.spawner = spawner;
        this.signer = signer;
    }

    /** Applies on the next connection; changing the preference never disconnects a peer. */
    public void setP2pAttemptTimeout(Duration timeout) {
        p2pAttemptTimeout = P2PConnection.validateP2pAttemptTimeout(timeout);
        if (lobbyManager != null) lobbyManager.setP2pAttemptTimeout(p2pAttemptTimeout);
    }

    public Duration getP2pAttemptTimeout() { return p2pAttemptTimeout; }

    public void setTurnServer(@Nullable String turnServer) {
        this.turnServer = turnServer;
        if (lobbyManager != null) {
            lobbyManager.setTurnServer(turnServer);
        }
    }

    /**
     * Returns the fallback orphan grace period used by fragments that do not
     * provide their own value. This setting applies only to reserved network
     * IDs; shared and persistent IDs use authority reassignment instead.
     */
    public Duration getNetworkOrphanGracePeriod() {
        return networkOrphanGracePeriod;
    }

    /**
     * Sets the fallback orphan grace period used by fragments that do not
     * provide their own value. A zero duration enables immediate cleanup.
     * Negative durations are rejected.
     *
     * @param gracePeriod non-negative fallback grace period
     * @throws NullPointerException if {@code gracePeriod} is {@code null}
     * @throws IllegalArgumentException if {@code gracePeriod} is negative
     */
    public void setNetworkOrphanGracePeriod(Duration gracePeriod) {
        Objects.requireNonNull(gracePeriod, "gracePeriod");
        if (gracePeriod.isNegative()) {
            throw new IllegalArgumentException("gracePeriod cannot be negative");
        }
        networkOrphanGracePeriod = gracePeriod;
    }

    /** Change the signer used for future lobbies, never the identity of a running connection. */
    public void setIdleSigner(NostrSigner nextSigner) {
        Objects.requireNonNull(nextSigner, "signer");
        if (connection != null) {
            throw new IllegalStateException("Cannot change signer while a lobby is connected");
        }
        if (signer == nextSigner) return;
        ComponentManager manager = getComponentManager();
        if (lobbyManager != null && manager != null) {
            LobbyManager replacement = createLobbyManager(manager, nextSigner);
            LobbyManager previous = lobbyManager;
            lobbyManager = replacement;
            signer = nextSigner;
            invalidateLocalPeerPublicKey();
            previous.close();
        } else {
            signer = nextSigner;
        }
    }

    private LobbyManager createLobbyManager(ComponentManager mng, NostrSigner activeSigner) {
        NostrPublicKey appId = mng.getSettings().getAppId();
        Number version = mng.getSettings().getNumber("VersionCode", 0);
        RelayList relays = mng.getSettings().getNostrRelays();
        LobbyManager manager = new LobbyManager(
            relays.get("lobby"), activeSigner, appId.asHex(), version.intValue(), mng.getRunner());
        manager.setP2pAttemptTimeout(p2pAttemptTimeout);
        if (turnServer != null && !turnServer.isEmpty()) manager.setTurnServer(turnServer);
        return manager;
    }

    @Override
    protected void onEnable(ComponentManager mng, boolean firstTime) {
        NostrSigner active = signer != null ? signer : new NostrKeyPairSigner(new NostrKeyPair());
        lobbyManager = createLobbyManager(mng, active);
    }

    @Override
    protected void onDisable(ComponentManager mng) {
        disconnectFromLobby();
        if (lobbyManager != null) {
            lobbyManager.close();
            lobbyManager = null;
        }
        synchronized (inboundMessages) {
            for (InboundMessage inbound : inboundMessages) if (inbound.reservation != null) inbound.reservation.close();
            inboundMessages.clear();
            inboundPeerUsage.clear();
            inboundBytes = 0;
        }
        registeredActionHandlers.clear();
        recentReservedDespawns.clear();
        pendingDespawnHandlers.clear();
        registeredMessageHandlers.clear();
    }

    public void listLobbies(
        String words,
        int limit,
        @Nullable Map<String, String> dataFilter,
        BiConsumer<LobbyCursor, Throwable> callback
    ) {
        if (lobbyManager == null) {
            callback.accept(null, new IllegalStateException("TiledNetworkComponent is not enabled"));
            return;
        }
        lobbyManager.listLobbies(words, limit, dataFilter, callback);
    }

    public void listLobbies(BiConsumer<LobbyCursor, Throwable> callback) {
        listLobbies("", 24, null, callback);
    }

    public void connectToLobby(Lobby lobby, String passphrase) throws Exception {
        Objects.requireNonNull(lobby, "lobby");
        if (lobbyManager == null) {
            throw new IllegalStateException(getClass().getSimpleName()+" is not enabled");
        }
        // disconnect first (just make sure the state is clean)
        disconnectFromLobby();

        // connect!
        long generation = connectionGeneration;
        P2PConnection conn = lobbyManager.connectToLobby(lobby, passphrase);
        if (generation != connectionGeneration) {
            conn.close();
            throw new java.util.concurrent.CancellationException("Lobby connection was cancelled.");
        }
        conn.addConnectionListener(connectionListener);
        conn.addMessageListener(messageListener);

        connection = conn;
        invalidateLocalPeerPublicKey();
        connectedLobby = lobby;
    }

    public void createLobby(
        String passphrase,
        Map<String, String> data,
        Duration expiration,
        BiConsumer<Lobby, Throwable> callback
    ) {
        if (lobbyManager == null) {
            callback.accept(null, new IllegalStateException(getClass().getSimpleName()+" is not enabled"));
            return;
        }
        Map<String, String> safeData = data != null ? data : Collections.emptyMap();
        Duration safeExpiration = expiration != null ? expiration : Duration.ofHours(12);
        lobbyManager.createLobby(passphrase, safeData, safeExpiration, callback);
    }

    public void disconnectFromLobby() {
        connectionGeneration++;
        recentReservedDespawns.clear();
        pendingDespawnHandlers.clear();
        if (connection != null) {
            try {
                connection.removeMessageListener(messageListener);
                connection.removeConnectionListener(connectionListener);
                connection.close();
            } catch (Exception ex) {
                log.log(Level.FINE, "Error while disconnecting lobby", ex);
            }
        }
        connection = null;
        connectedLobby = null;
        connectedPeers.clear();
        synchronized (inboundMessages) {
            for (InboundMessage inbound : inboundMessages) if (inbound.reservation != null) inbound.reservation.close();
            inboundMessages.clear();
            inboundPeerUsage.clear();
            inboundBytes = 0;
        }
        invalidateLocalPeerPublicKey();
        invalidateKnownPeerPublicKeys();
    }

    public Lobby getLobby() {
        return connectedLobby;
    }

    public @Nullable P2PConnection getConnection() {
        return connection;
    }

    public boolean isNetworkSessionActive() {
        return connection != null && connection.isRunning();
    }
  
    public Player getLocalPlayerInfo(){
        PlayerManagerComponent players = getInstanceOf(PlayerManagerComponent.class);
        if(players == null || connection == null){
            return null;
        }
        try {
            return players.getPlayer(connection.getLocalSigner());
        } catch (Exception ex) {
            return null;
        }
    }

    public @Nullable Player getLocalPlayer() {
        return getLocalPlayerInfo();
    }

    public List<Player> getDiscoveredPlayers() {
        List<Player> discovered = new ArrayList<>();
        for (RemotePeer peer : connectedPeersRO) {
            Player p = getRemotePlayerInfo(peer);
            if (p != null) {
                discovered.add(p);
            }
        }
        return Collections.unmodifiableList(discovered);
    }

    public Player getRemotePlayerInfo(RemotePeer peer){
        PlayerManagerComponent players = getInstanceOf(PlayerManagerComponent.class);
        if(players == null || connection == null || peer == null){
            return null;
        }
        try {
            return players.getPlayer(peer);
        } catch (Exception ex) {
            return null;
        }
    }

    public List<RemotePeer> getRemotePeers() {
        return connectedPeersRO;
    }

    /** Disconnects a remote peer from this local room view. */
    public void disconnectPeer(@Nullable NostrPublicKey peer) {
        if (connection != null && peer != null) {
            connection.disconnectPeer(peer);
        }
    }

    public @Nullable NostrPublicKey getLocalPeerPublicKey() {
        NostrSigner localSigner = connection != null ? connection.getLocalSigner() : null;
        if (localSigner == null) {
            if (cachedLocalPeerSigner != null || cachedLocalPeerPublicKey != null || cachedLocalPeerPublicKeyResolved) {
                invalidateLocalPeerPublicKey();
            }
            return null;
        }
        if (localSigner != cachedLocalPeerSigner) {
            cachedLocalPeerSigner = localSigner;
            cachedLocalPeerPublicKey = null;
            cachedLocalPeerPublicKeyResolved = false;
            invalidateKnownPeerPublicKeys();
        }
        if (cachedLocalPeerPublicKeyResolved) {
            return cachedLocalPeerPublicKey;
        }
        try {
            var publicKeyTask = localSigner.getPublicKey();
            if (publicKeyTask == null) {
                return null;
            }
            NostrPublicKey publicKey = publicKeyTask.await();
            cachedLocalPeerPublicKey = publicKey;
            cachedLocalPeerPublicKeyResolved = publicKey != null;
            invalidateKnownPeerPublicKeys();
            return publicKey;
        } catch (Exception ex) {
            return null;
        }
    }

    public @Nullable String getLocalPeerId() {
        NostrPublicKey key = getLocalPeerPublicKey();
        return key != null ? key.asHex() : null;
    }

    public Set<NostrPublicKey> getKnownPeerPublicKeys() {
        NostrPublicKey local = getLocalPeerPublicKey();
        if (
            cachedKnownPeerPublicKeys != null
                && cachedKnownPeerSetVersion == connectedPeerSetVersion
                && Objects.equals(cachedKnownPeerLocalPublicKey, local)
        ) {
            return cachedKnownPeerPublicKeys;
        }
        Set<NostrPublicKey> peers = new LinkedHashSet<>();
        for (RemotePeer peer : connectedPeersRO) {
            if (peer == null || peer.getRemotePeer() == null || peer.getRemotePeer().getPubkey() == null) {
                continue;
            }
            peers.add(peer.getRemotePeer().getPubkey());
        }
        if (local != null) {
            peers.add(local);
        }
        cachedKnownPeerSetVersion = connectedPeerSetVersion;
        cachedKnownPeerLocalPublicKey = local;
        cachedKnownPeerPublicKeys = Collections.unmodifiableSet(peers);
        List<NostrPublicKey> sortedPeers = new ArrayList<>(peers);
        sortedPeers.sort((left, right) -> left.asHex().compareTo(right.asHex()));
        cachedSortedKnownPeerPublicKeys = Collections.unmodifiableList(sortedPeers);
        cachedActiveOwners.clear();
        return cachedKnownPeerPublicKeys;
    }

    /** Reuses the cached topology unless a sender arrived before its connection callback. */
    Set<NostrPublicKey> getKnownPeerPublicKeysIncluding(@Nullable NostrPublicKey peer) {
        Set<NostrPublicKey> knownPeers = getKnownPeerPublicKeys();
        if (peer == null || knownPeers.contains(peer)) {
            return knownPeers;
        }
        Set<NostrPublicKey> peersWithSender = new LinkedHashSet<>(knownPeers);
        peersWithSender.add(peer);
        return peersWithSender;
    }

    private List<NostrPublicKey> getSortedKnownPeerPublicKeys() {
        getKnownPeerPublicKeys();
        return cachedSortedKnownPeerPublicKeys != null
            ? cachedSortedKnownPeerPublicKeys
            : Collections.emptyList();
    }

 

    public boolean isPeerKnown(@Nullable String peerId) {
        if (peerId == null || peerId.isEmpty()) {
            return false;
        }
        try {
            NostrPublicKey key = peerId.startsWith("npub")
                ? NostrPublicKey.fromBech32(peerId)
                : NostrPublicKey.fromHex(peerId);
            return getKnownPeerPublicKeys().contains(key);
        } catch (Exception ex) {
            return false;
        }
    }

    public @Nullable String resolveActiveOwnerPeerId(@Nullable BigInteger networkId) {
        NostrPublicKey owner = resolveActiveOwnerPeerPublicKey(networkId);
        return owner != null ? owner.asHex() : null;
    }

    public @Nullable NostrPublicKey resolveActiveOwnerPeerPublicKey(@Nullable BigInteger networkId) {
        if (networkId == null || networkId.signum() < 0) {
            return null;
        }
        List<NostrPublicKey> sortedPeers = getSortedKnownPeerPublicKeys();
        if (cachedActiveOwners.containsKey(networkId)) {
            return cachedActiveOwners.get(networkId);
        }
        NostrPublicKey owner = NetcodeAuthorityAssignment.getPeerWithAuthorityFromSortedPeers(
            networkId,
            sortedPeers
        );
        cachedActiveOwners.put(networkId, owner);
        return owner;
    }

    public BigInteger getNextTemporaryNetworkUID() {
        BigInteger ownerKey = requireLocalPeerKey();
        long seq = localReservedCounter.getAndIncrement();
        if (seq > NetcodePartitioning.RESERVED_SEQ_MASK.longValue()) {
            throw new IllegalStateException("Temporary network id range exhausted for local peer.");
        }
        return NetcodePartitioning.nextLocalReservedId(ownerKey, seq);
    }

    public BigInteger getNextPersistentNetworkUID() {
        BigInteger ownerKey = requireLocalPeerKey();
        long seq = localPersistentCounter.getAndIncrement();
        if (seq >= NetcodePartitioning.PERSISTENT_BLOCK_SIZE.longValue()) {
            throw new IllegalStateException("Persistent network id range exhausted for local peer.");
        }
        return NetcodePartitioning.nextLocalPersistentReservedId(ownerKey, seq);
    }

   

    private BigInteger requireLocalPeerKey() {
        NostrPublicKey local = getLocalPeerPublicKey();
        if (local == null) {
            throw new IllegalStateException("Local peer public key is not available.");
        }
        return new BigInteger(local.asHex(), 16);
    }


    public void sendMessageBroadcast(Message message, int channel, boolean reliable) {
        message.setReliable(reliable);
        for (RemotePeer conn : connectedPeersRO){
            conn.send(channel, message);
        }
    }

    public void sendMessageToPeer(RemotePeer peer, Message message, int channel, boolean reliable) {
        if (peer == null) {
            return;
        }
        message.setReliable(reliable);
        peer.send(channel, message);
    }

    @Override
    public void updateAppLogic(ComponentManager mng, float tpf) {
        for (int processed = 0; processed < P2PConnection.MAX_INBOUND_COUNT; processed++) {
            InboundMessage inbound;
            synchronized (inboundMessages) {
                inbound = inboundMessages.poll();
                if (inbound == null) break;
                inboundBytes -= inbound.bytes;
                long[] usage = inboundPeerUsage.get(inbound.fromPeer);
                if (usage != null) {
                    usage[0]--;
                    usage[1] -= inbound.bytes;
                    if (usage[0] == 0) inboundPeerUsage.remove(inbound.fromPeer);
                }
            }
            try {
                if (inbound.message != null && (inbound.reservation == null
                        || connection != null && connection.isCurrentPeer(inbound.fromPeer))) dispatchMessage(inbound);
            } finally {
                if (inbound.reservation != null) inbound.reservation.close();
            }
        }

        long nowNanos = System.nanoTime();
        updateOrphanLifecycle(nowNanos);
        Iterator<Entry<NetcodeFragment, RegisteredHandler>> handlers =
            registeredActionHandlers.entrySet().iterator();
        while (handlers.hasNext()) {
            Entry<NetcodeFragment, RegisteredHandler> entry = handlers.next();
            NetcodeFragment handler = entry.getKey();
            if (!isHandlerAttached(handler)) {
                handlers.remove();
                cachedActiveOwners.remove(handler.getNetworkId());
                orphanLifecycleDirty = true;
                continue;
            }
            RegisteredHandler data = entry.getValue();
            boolean needsSnapshot = data.lastSnapshotNanos == Long.MIN_VALUE
                || nowNanos - data.lastSnapshotNanos >= data.snapshotIntervalNanos;

            if (!needsSnapshot || !handler.checkAuthority()) {
                continue;
            }

            for (int i = 0; i < connectedPeersRO.size(); i++) {
                RemotePeer peer = connectedPeersRO.get(i);
                SnapshotMessage snapshot = handler.requestSnapshot(peer);
                if(snapshot!=null){
                    snapshot.setComponentId(handler.getComponentId());
                    snapshot.setSource(ActionMessage.LOCAL_PEER);          
                    snapshot.setNetworkId(handler.getNetworkId());
                    sendMessageToPeer(peer, snapshot, snapshot.getChannel(), snapshot.isReliable());
                }
            }
            data.lastSnapshotNanos = nowNanos;
        }
        // Mounting a snapshot can defer registration until the next logic pass.
        // Remove those late handlers outside the registry iterator: removing an
        // entity may unregister its other components too.
        try {
            while (!pendingDespawnHandlers.isEmpty()) {
                NetcodeFragment handler = pendingDespawnHandlers.remove(pendingDespawnHandlers.size() - 1);
                if (spawner != null) spawner.despawn(this, handler);
            }
        } finally {
            pendingDespawnHandlers.clear();
        }
    }

    void rememberReservedDespawn(BigInteger networkId, String componentId, long nowNanos) {
        // Shared/persistent IDs may intentionally be reused by another map.
        // Only creator-reserved runtime IDs have terminal, non-reusable lives.
        if (!NetcodePartitioning.isReservedId(networkId)
                || componentId == null || componentId.isEmpty() || componentId.length() > 512) return;
        Iterator<Entry<DespawnTarget, Long>> previous = recentReservedDespawns.entrySet().iterator();
        while (previous.hasNext()) {
            Entry<DespawnTarget, Long> entry = previous.next();
            if (nowNanos - entry.getValue() < RECENT_DESPAWN_NANOS) break;
            previous.remove();
        }
        recentReservedDespawns.putIfAbsent(new DespawnTarget(networkId, componentId), nowNanos);
        if (recentReservedDespawns.size() > MAX_RECENT_DESPAWNS) {
            Iterator<DespawnTarget> oldest = recentReservedDespawns.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    boolean wasReservedTargetDespawned(BigInteger networkId, String componentId, long nowNanos) {
        if (recentReservedDespawns.isEmpty() || !NetcodePartitioning.isReservedId(networkId)) return false;
        DespawnTarget target = new DespawnTarget(networkId, componentId);
        Long removedAt = recentReservedDespawns.get(target);
        if (removedAt == null) return false;
        if (nowNanos - removedAt < RECENT_DESPAWN_NANOS) return true;
        recentReservedDespawns.remove(target);
        return false;
    }

    private boolean isRemoteAuthority(RemotePeer source, BigInteger networkId) {
        NostrPublicKey sender = source != null && source.getRemotePeer() != null
            ? source.getRemotePeer().getPubkey() : null;
        return NetcodeAuthorityAssignment.hasAuthority(sender, networkId,
            getKnownPeerPublicKeysIncluding(sender), getLocalPeerPublicKey());
    }

    /**
     * Advances the reserved-ID orphan state machine.
     *
     * <p>Loss of the original owner starts a grace timer. Reconnection before
     * expiry cancels that timer. Once it expires, every surviving replica is
     * notified exactly once. This method never attempts to resolve or assign a
     * replacement owner; shared and persistent IDs are excluded before owner
     * resolution and continue through the normal reassignment path.</p>
     */
    private void updateOrphanLifecycle(long nowNanos) {
        if (!isNetworkSessionActive() || registeredActionHandlers.isEmpty()) {
            return;
        }
        long topologyVersion = connectedPeerSetVersion;
        if (!orphanLifecycleDirty
                && !hasPendingOrphans
                && orphanLifecycleTopologyVersion == topologyVersion) {
            return;
        }
        orphanLifecycleDirty = false;
        orphanLifecycleTopologyVersion = topologyVersion;
        hasPendingOrphans = false;
        orphanLifecycleHandlers.clear();
        orphanLifecycleHandlers.addAll(registeredActionHandlers.keySet());
        for (NetcodeFragment handler : orphanLifecycleHandlers) {
            RegisteredHandler data = registeredActionHandlers.get(handler);
            if (data == null || !isHandlerAttached(handler)) {
                continue;
            }
            BigInteger networkId = handler.getNetworkId();
            if (networkId == null || networkId.signum() < 0) {
                continue;
            }
            if (!NetcodePartitioning.isReservedId(networkId)) {
                continue;
            }
            if (data.authorityTopologyVersion != topologyVersion) {
                data.authorityTopologyVersion = topologyVersion;
                NostrPublicKey owner = resolveActiveOwnerPeerPublicKey(networkId);
                if (!data.authorityInitialized) {
                    data.authorityInitialized = true;
                    data.lastAuthorityOwner = owner;
                    if (owner == null) {
                        data.orphanedSinceNanos = nowNanos;
                    }
                } else if (owner == null) {
                    if (data.orphanedSinceNanos == Long.MIN_VALUE && !data.orphanNotified) {
                        data.orphanedOwner = data.lastAuthorityOwner;
                        data.orphanedSinceNanos = nowNanos;
                    }
                } else {
                    data.lastAuthorityOwner = owner;
                    data.orphanedOwner = null;
                    data.orphanedSinceNanos = Long.MIN_VALUE;
                    data.orphanNotified = false;
                }
            }
            if (data.orphanNotified || data.orphanedSinceNanos == Long.MIN_VALUE) {
                continue;
            }
            Duration gracePeriod = handler.getNetworkOrphanGracePeriod();
            if (gracePeriod == null) {
                gracePeriod = networkOrphanGracePeriod;
            }
            long graceNanos = 0L;
            if (!gracePeriod.isNegative()) {
                try {
                    graceNanos = gracePeriod.toNanos();
                } catch (ArithmeticException ex) {
                    graceNanos = Long.MAX_VALUE;
                }
            }
            if (nowNanos - data.orphanedSinceNanos < graceNanos) {
                hasPendingOrphans = true;
                continue;
            }
            Set<NostrPublicKey> peers = getKnownPeerPublicKeys();
            NostrPublicKey localPeer = getLocalPeerPublicKey();
            NostrPublicKey cleanupCoordinator = NetcodeAuthorityAssignment.getOrphanCleanupCoordinator(
                networkId,
                peers
            );
            NetcodeOrphanContext context = new NetcodeOrphanContext(
                networkId,
                handler.getComponentId(),
                data.orphanedOwner,
                cleanupCoordinator,
                localPeer
            );
            data.orphanNotified = true;
            try {
                handler.onNetworkOrphaned(context);
            } catch (Throwable ex) {
                log.log(Level.WARNING,
                    "Error cleaning orphaned network fragment. componentId=" + handler.getComponentId()
                        + ", networkId=" + networkId,
                    ex);
            }
        }
        orphanLifecycleHandlers.clear();
    }

    private void dispatchMessage(InboundMessage inbound) {
        Message message = inbound.getMessage();
        boolean handled = dispatchTypedMessage(inbound.getFromPeer(), message);
        if(!(message instanceof ActionMessage)){
            if (!handled) {
                log.log(Level.FINEST, "Received unknown message type: " + message.getClass().getName());
            }
            return;
        }
        ActionMessage actionMessage = (ActionMessage) message;
        actionMessage.setSource(inbound.getFromPeer());
        NetcodeFragment handler = findRegisteredHandler(actionMessage);
        if (handler != null && !isHandlerAttached(handler)) {
            unregisterActionHandler(handler);
            handler = null;
        }
        if (actionMessage instanceof NetcodeDespawnActionMessage) {
            if (handler == null) {
                if (isRemoteAuthority(inbound.getFromPeer(), actionMessage.getNetworkId())) {
                    rememberReservedDespawn(actionMessage.getNetworkId(), actionMessage.getComponentId(), System.nanoTime());
                    return;
                }
                log.log(Level.WARNING,
                    "Dropping despawn message: target handler not found for componentId="
                        + actionMessage.getComponentId()
                        + ", networkId=" + actionMessage.getNetworkId()
                        + ", fromPeer="
                        + (inbound.getFromPeer() != null && inbound.getFromPeer().getRemotePeer() != null
                            && inbound.getFromPeer().getRemotePeer().getPubkey() != null
                            ? inbound.getFromPeer().getRemotePeer().getPubkey().asHex()
                            : "unknown")
                );
                return;
            }
            if (handler.checkAuthority(inbound.getFromPeer())) {            
                rememberReservedDespawn(actionMessage.getNetworkId(), actionMessage.getComponentId(), System.nanoTime());
                if (spawner != null) {
                    spawner.despawn(this, handler);
                }
            }
            return;
        }
        if(actionMessage instanceof SnapshotMessage){
            SnapshotMessage snapshotMessage = (SnapshotMessage) actionMessage;
            if (wasReservedTargetDespawned(snapshotMessage.getNetworkId(), snapshotMessage.getComponentId(), System.nanoTime())) {
                return;
            }
            if(handler!=null){
                if(handler.checkAuthority(inbound.getFromPeer())){
                    try {
                        handler.onSnapshot(snapshotMessage);
                    } catch (Throwable ex) {
                        log.log(Level.WARNING, "Error applying snapshot to existing handler. componentId="
                            + actionMessage.getComponentId() + ", networkId=" + actionMessage.getNetworkId(), ex);
                        unregisterActionHandler(handler);
                    }
                }
                return;
            }

            // Handler not found. Validate authority first.
            BigInteger networkId = snapshotMessage.getNetworkId();
            boolean hasAuthority = isRemoteAuthority(inbound.getFromPeer(), networkId);

            if(!hasAuthority){
                log.log(Level.WARNING, "Received snapshot message for networkId " + networkId + " without sender authority");
                return;
            }

            if(spawner==null){
                return;
            }

            handler = spawner.spawn(this, snapshotMessage);
            if(handler==null || !isHandlerAttached(handler)){
                return;
            }
            this.registerActionHandler(handler);
            try {
                handler.onSnapshot(snapshotMessage);
            } catch (Throwable ex) {
                log.log(Level.WARNING, "Error applying snapshot to spawned handler. componentId="
                    + actionMessage.getComponentId() + ", networkId=" + actionMessage.getNetworkId(), ex);
                unregisterActionHandler(handler);
            }
        }else{
            Iterator<NetcodeFragment> it = registeredActionHandlers.keySet().iterator();
            while (it.hasNext()) {
                NetcodeFragment candidate = it.next();
                if (!isHandlerAttached(candidate)) {
                    it.remove();
                    cachedActiveOwners.remove(candidate.getNetworkId());
                    continue;
                }
                if(
                    !Objects.equals(candidate.getNetworkId(), actionMessage.getNetworkId()) 
                    || !Objects.equals(candidate.getComponentId(), actionMessage.getComponentId())
                ){
                    continue;
                }

                ComponentActionHandler.Selection best = ComponentActionHandler.selectBest(
                    candidate,
                    actionMessage.getComponentId(),
                    actionMessage,
                    ComponentActionOrigin.REMOTE,
                    candidate::checkAuthority,
                    () -> candidate.checkAuthority(inbound.getFromPeer())
                );
                if(best!=null){
                    best.getHandler().invoke(candidate, actionMessage);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private boolean dispatchTypedMessage(RemotePeer source, Message message) {
        CopyOnWriteArrayList<NetworkMessageHandler<? extends Message>> handlers =
            registeredMessageHandlers.get(message.getClass());
        if (handlers == null || handlers.isEmpty()) {
            return false;
        }
        for (NetworkMessageHandler<? extends Message> handler : handlers) {
            try {
                ((NetworkMessageHandler<Message>) handler).onMessage(source, message);
            } catch (Throwable ex) {
                log.log(Level.WARNING,
                    "Error handling network message " + message.getClass().getName(), ex);
            }
        }
        return true;
    }

    private @Nullable NetcodeFragment findRegisteredHandler(ActionMessage actionMessage) {
        Iterator<NetcodeFragment> it = registeredActionHandlers.keySet().iterator();
        while (it.hasNext()) {
            NetcodeFragment h = it.next();
            if (!isHandlerAttached(h)) {
                it.remove();
                cachedActiveOwners.remove(h.getNetworkId());
                continue;
            }
            if (
                Objects.equals(h.getComponentId(), actionMessage.getComponentId())
                && Objects.equals(h.getNetworkId(), actionMessage.getNetworkId())
            ) {
                return h;
            }
        }
        return null;
    }

    private boolean isHandlerAttached(@Nullable NetcodeFragment handler) {
        if (!(handler instanceof Component)) {
            return true;
        }
        Component cmp = (Component) handler;
        return cmp.getComponentManager() != null;
    }

    public void invalidateLocalPeerPublicKey() {
        cachedLocalPeerSigner = null;
        cachedLocalPeerPublicKey = null;
        cachedLocalPeerPublicKeyResolved = false;
        invalidateKnownPeerPublicKeys();
    }

    private void invalidateKnownPeerPublicKeys() {
        connectedPeerSetVersion++;
        cachedKnownPeerSetVersion = -1;
        cachedKnownPeerLocalPublicKey = null;
        cachedKnownPeerPublicKeys = null;
        cachedSortedKnownPeerPublicKeys = null;
        cachedActiveOwners.clear();
    }

   
 
}
