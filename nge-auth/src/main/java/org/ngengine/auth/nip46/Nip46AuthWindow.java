/**
 * Copyright (c) 2025-2026, Nostr Game Engine
 * 
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 * 
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 * 
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 * 
 * 3. Neither the name of the copyright holder nor the names of its
 *    contributors may be used to endorse or promote products derived from
 *    this software without specific prior written permission.
 * 
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
 * FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 * 
 * Nostr Game Engine is a fork of the jMonkeyEngine, which is licensed under
 * the BSD 3-Clause License. 
 */

package org.ngengine.auth.nip46;

import com.jme3.math.Vector3f;
import com.jme3.texture.Image;
import com.jme3.texture.Texture;
import com.jme3.texture.Texture2D;
import com.jme3.util.BufferUtils;
import org.ngengine.gui.guix.NLoadingSpinner;
import org.ngengine.gui.guix.NTextInput;
import org.ngengine.gui.guix.containers.NColumn;
import org.ngengine.gui.guix.containers.NPanel;
import org.ngengine.gui.component.QuadBackgroundComponent;
import org.ngengine.gui.qr.QrCode;
import org.ngengine.gui.guix.win.NWindow;
import org.ngengine.gui.guix.win.NToast.ToastType;

import java.util.function.Consumer;
import java.util.logging.Logger;
import org.ngengine.auth.AuthConfig;
import org.ngengine.gui.Button;
import org.ngengine.gui.FillMode;
import org.ngengine.gui.HAlignment;
import org.ngengine.gui.Label;
import org.ngengine.gui.guix.containers.NContainer;
import org.ngengine.nostr4j.keypair.NostrKeyPair;
import org.ngengine.nostr4j.nip46.BunkerUrl;
import org.ngengine.nostr4j.nip46.Nip46AppMetadata;
import org.ngengine.nostr4j.nip46.NostrconnectUrl;
import org.ngengine.nostr4j.signer.NostrNIP46Signer;
import org.ngengine.platform.AsyncTask;
import org.ngengine.platform.NGEPlatform;

public class Nip46AuthWindow extends NWindow<AuthConfig> {

    private static final Logger logger = Logger.getLogger(Nip46AuthWindow.class.getName());
    protected NostrNIP46Signer signer;
    protected NostrconnectUrl nostrConnectUrl = null;
    private boolean qrRequested;
    private boolean listening;
    private boolean dismissed;
    private boolean connecting;
    private boolean storedAuthFailed;
    private boolean storedAuthAttempted;
    private NTextInput bunkerField;

    protected Consumer<Throwable> onChallenge(String challenge, String data) {
        logger.fine("Remote signer requested a challenge.");
        AsyncTask<Nip46ChallengeWindow> win = NGEPlatform.get().wrapPromise((res, rej) -> {
            Nip46ChallengeWindow w = getManager().showWindow(Nip46ChallengeWindow.class,
                    new String[] { challenge, data }

            );
            res.accept(w);
        });
        return (e -> {
            getManager().runInThread(() -> {
                logger.info("Challenge closed");
                win.then(w -> {
                    w.closeAndShowPrevious();
                    return null;
                });
            });
        });
    }

    @Override
    protected void compose(Vector3f size, AuthConfig opt) throws Exception {
        setBackAction(win -> {
            dismissed = true;
            if (signer != null) signer.close();
            closeAndShowPrevious();
        });
        if (opt.getForNpub() != null && !storedAuthFailed) {
            renderLoadingScreen(size, opt, "Check your remote signer.");
            if (!storedAuthAttempted) {
                storedAuthAttempted = true;
                connecting = true;
                try {
                    signer = (NostrNIP46Signer) opt.getAuth().load(opt.getForNpub(), null);
                    attachChallengeHandler(opt);
                    getManager().runInThread(() -> finish(opt, signer, size));
                } catch (Exception ex) {
                    connecting = false;
                    storedAuthFailed = true;
                    getManager().showToast(ex);
                    invalidate();
                }
            }
        } else if (connecting) {
            renderLoadingScreen(size, opt, null);
        } else if (qrRequested) {
            renderQrScreen(size, opt);
        } else {
            renderAuthScreen(size, opt);
            if (!opt.getStrategy().getNip46RemoteIdentityStrategy().isAllowBunker() && !listening) {
                startQr(size, opt);
            }
        }
    }

    private void attachChallengeHandler(AuthConfig opt) {
        signer.setChallengeHandler((challenge, data) -> {
            if (dismissed) return null;
            try {
                return onChallenge(challenge, data);
            } catch (Exception ex) {
                logger.warning("Failed to open the remote signer challenge.");
                return null;
            }
        }, opt.getStrategy().getNip46RemoteIdentityStrategy().getChallengeTimeout());
    }

    private void ensureSigner(AuthConfig opt) {
        if (signer != null) return;
        var strategy = opt.getStrategy().getNip46RemoteIdentityStrategy();
        Nip46AppMetadata metadata = strategy.getMetadata();
        NostrKeyPair appKeyPair = strategy.getAppKeyPair();
        signer = new NostrNIP46Signer(metadata, appKeyPair);
        attachChallengeHandler(opt);
    }

    private void startQr(Vector3f size, AuthConfig opt) {
        var strategy = opt.getStrategy().getNip46RemoteIdentityStrategy();
        if (!strategy.isAllowNostrConnect()) return;
        qrRequested = true;
        invalidate();
        if (listening) return;
        listening = true;
        try {
            ensureSigner(opt);
            signer.listen(strategy.getRelays(), url -> getManager().runInThread(() -> {
                nostrConnectUrl = url;
                if (!dismissed && qrRequested && !connecting) invalidate();
            }), strategy.getTimeout()).then(connected -> {
                getManager().runInThread(() -> finish(opt, connected, size));
                return null;
            }).catchException(ex -> getManager().runInThread(() -> {
                listening = false;
                nostrConnectUrl = null;
                if (!dismissed && qrRequested && !connecting) {
                    qrRequested = false;
                    getManager().showToast(ToastType.WARNING, "Could not start the remote signer QR code.");
                    invalidate();
                }
            }));
        } catch (Exception ex) {
            listening = false;
            qrRequested = false;
            getManager().showToast(ToastType.WARNING, "Could not start the remote signer QR code.");
            invalidate();
        }
    }

    private void finish(AuthConfig opt, NostrNIP46Signer connected, Vector3f size) {
        if (dismissed) return;
        try {
            auth(opt, connected);
            dismissed = true;
        } catch (Exception ex) {
            connecting = false;
            storedAuthFailed = true;
            qrRequested = false;
            getManager().showToast(ToastType.WARNING, "Could not complete the remote signer login.");
            invalidate();
        }
    }

    protected void renderLoadingScreen(Vector3f size, AuthConfig opt, String msg) {
        setTitle("NIP-46");
        getContent().clearChildren();
        NColumn content = getContent().addCol();
        Label label = new Label(msg == null ? "Connecting to remote signer…" : msg);
        label.setTextHAlignment(HAlignment.Center);
        content.addChild(label);
        NLoadingSpinner spinner = new NLoadingSpinner();
        float side = getManager().getLogicalHeight() * .06f;
        spinner.setPreferredSize(new Vector3f(side, side, 0));
        content.addChild(spinner);
    }

    private Texture2D qrTexture;
    private NostrconnectUrl renderedQrUrl;

    private void renderQrScreen(Vector3f size, AuthConfig opt) {
        setTitle("NIP-46");
        var content = getContent();
        content.clearChildren();
        float viewportWidth = getManager().getLogicalWidth();
        float viewportHeight = getManager().getLogicalHeight();
        boolean narrow = viewportWidth < viewportHeight * 1.15f;
        NContainer layout;
        if (narrow) {
            var column = content.addCol();
            column.setFillMode(FillMode.None, FillMode.None);
            layout = column;
        } else {
            var row = content.addRow();
            row.setFillMode(FillMode.None, FillMode.None);
            layout = row;
        }
        if (nostrConnectUrl != null) {
            String pairingLink = nostrConnectUrl.toString();
            if (renderedQrUrl != nostrConnectUrl || qrTexture == null) {
                qrTexture = pairingTexture(pairingLink);
                renderedQrUrl = nostrConnectUrl;
            }
            // The context may use normalized coordinates (height = 1).
            // Use the viewport, not a pixel floor or the previous window size.
            float side = Math.min(viewportWidth * (narrow ? .58f : .40f), viewportHeight * .46f);
            NPanel qr = new NPanel();
            qr.setName("auth.nip46.pairingCode");
            qr.setPreferredSize(side, side);
            qr.setBackground(new QuadBackgroundComponent(qrTexture));
            layout.addChild(qr);
        }
        NColumn controls = layout.addCol();
        controls.setFillMode(FillMode.Even, FillMode.None);
        Label instruction = new Label(nostrConnectUrl == null
                ? "Preparing pairing QR…" : "Scan with a remote signer");
        instruction.setTextHAlignment(HAlignment.Center);
        controls.addChild(instruction);
        if (nostrConnectUrl == null) {
            NLoadingSpinner spinner = new NLoadingSpinner();
            float side = viewportHeight * .06f;
            spinner.setPreferredSize(new Vector3f(side, side, 0));
            controls.addChild(spinner);
        } else {
            String pairingLink = nostrConnectUrl.toString();
            Button copy = new Button("Copy pairing link");
            copy.setTextHAlignment(HAlignment.Center);
            controls.addChild(copy);
            copy.addClickCommands(src -> NGEPlatform.get().setClipboardContent(pairingLink));
        }
        if (opt.getStrategy().getNip46RemoteIdentityStrategy().isAllowBunker()) {
            Button back = new Button("Use a bunker link");
            back.setTextHAlignment(HAlignment.Center);
            controls.addChild(back);
            back.addClickCommands(src -> {
                qrRequested = false;
                invalidate();
            });
        }
    }

    private static Texture2D pairingTexture(String pairingLink) {
        QrCode qr = QrCode.encodeText(pairingLink, QrCode.Ecc.MEDIUM);
        int quiet = 4;
        int side = qr.size + quiet * 2;
        var pixels = BufferUtils.createByteBuffer(side * side * 4);
        for (int y = side - 1; y >= 0; y--) {
            for (int x = 0; x < side; x++) {
                byte c = (byte) (qr.getModule(x - quiet, y - quiet) ? 0 : 255);
                pixels.put(c).put(c).put(c).put((byte) 255);
            }
        }
        pixels.flip();
        Texture2D texture = new Texture2D(new Image(Image.Format.RGBA8, side, side, pixels));
        texture.setMagFilter(Texture.MagFilter.Nearest);
        texture.setMinFilter(Texture.MinFilter.NearestNoMipMaps);
        return texture;
    }

    protected void renderAuthScreen(Vector3f size, AuthConfig opt) {
        setTitle("NIP-46");
        getContent().clearChildren();
        NColumn content = getContent().addCol();
        var strategy = opt.getStrategy().getNip46RemoteIdentityStrategy();

        if (strategy.isAllowBunker()) {
            if (bunkerField == null) {
                bunkerField = new NTextInput();
                bunkerField.setName("auth.nip46.bunker");
                bunkerField.setLabel("Enter a bunker:// link");
                bunkerField.setSingleLine(true);
                bunkerField.setIsSecretInput(true);
            }
            bunkerField.setPreferredWidth(size.x * .70f);
            content.addChild(bunkerField);
            Button connect = new Button("Connect");
            connect.setTextHAlignment(HAlignment.Center);
            content.addChild(connect);
            connect.addClickCommands(src -> connectBunker(size, opt));
        }
        if (strategy.isAllowNostrConnect()) {
            Button qr = new Button("Show pairing QR code");
            qr.setName("auth.nip46.qr");
            qr.setTextHAlignment(HAlignment.Center);
            content.addChild(qr);
            qr.addClickCommands(src -> startQr(size, opt));
        }
    }

    private void connectBunker(Vector3f size, AuthConfig opt) {
        if (dismissed || connecting) return;
        BunkerUrl url;
        try {
            url = BunkerUrl.parse(bunkerField.getText().strip());
        } catch (Exception ex) {
            getManager().showToast(ToastType.WARNING, "Enter a valid bunker:// link.");
            return;
        }
        connecting = true;
        try {
            ensureSigner(opt);
            invalidate();
            signer.connect(url).then(connected -> {
                getManager().runInThread(() -> finish(opt, connected, size));
                return null;
            }).catchException(ex -> getManager().runInThread(() -> failConnection(size, opt)));
        } catch (Exception ex) {
            failConnection(size, opt);
        }
    }

    private void failConnection(Vector3f size, AuthConfig opt) {
        if (dismissed) return;
        connecting = false;
        getManager().showToast(ToastType.WARNING, "Could not connect to the remote signer.");
        invalidate();
    }

    protected void auth(AuthConfig opt, NostrNIP46Signer signer) throws Exception {
        try {
            opt.getAuth().save(signer, null);
        } catch (Exception e) {
            getManager().showToast(e);
        }

        opt.getStrategy().getCallback().accept(signer);
        closeAndShowPrevious();
    }
}
