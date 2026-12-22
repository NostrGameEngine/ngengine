package org.ngengine.ads;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.jme3.bounding.BoundingBox;
import com.jme3.renderer.Camera;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.ngengine.nostrads.protocol.AdBidEvent;

class ImmersiveAdSpaceTest {

    private final ImmersiveAdSpace space = new ImmersiveAdSpace(BoundingBox::new, texture -> {}, key -> null, null);
    private final List<Boolean> results = new ArrayList<>();
    private final List<String> opened = new ArrayList<>();

    @Test
    void onlyAnExplicitClickReportsSuccessAndUsesTheLinkedLandingUrl() {
        String link = "https://example.test/landing?nostrads_offer=test-offer#details";
        space.setCurrentOffer("test-offer", results::add);
        assertFalse(space.hasClickableAd());
        assertFalse(space.click("test-offer", opened::add));
        showBid(link);

        ImmersiveAdCameraView view = new ImmersiveAdCameraView(null, new Camera(640, 480));
        view.beginSelection();
        view.select(space);
        assertTrue(results.isEmpty(), "Camera selection must not confirm a click");

        assertTrue(space.click("test-offer", opened::add));
        assertFalse(space.click("test-offer", opened::add));
        assertEquals(List.of(link), opened);
        assertEquals(List.of(true), results);
        assertFalse(space.hasClickableAd());
    }

    @Test
    void ignoresStaleClicksAndLateCompletionAfterReplacingAnOffer() {
        space.setCurrentOffer("old", results::add);
        showBid("https://example.test/old");
        space.setCurrentOffer("new", results::add);
        assertFalse(space.hasClickableAd());
        showBid("https://example.test/new");

        space.finishOffer(new StringBuilder("old").toString());
        assertFalse(space.click("old", opened::add));
        assertTrue(space.click("new", opened::add));
        assertEquals(List.of(false, true), results);
        assertEquals(List.of("https://example.test/new"), opened);
    }

    @Test
    void closesTheMatchingOfferByValueAndMakesItEligibleForRefresh() {
        space.setCurrentOffer("offer", results::add);
        showBid("https://example.test/");
        space.clearUpdateNeeded();
        space.finishOffer(new StringBuilder("offer").toString());
        assertFalse(space.hasClickableAd());
        assertFalse(space.click("offer", opened::add));
        assertTrue(space.isUpdateNeeded());
        assertEquals(List.of(false), results);
    }

    @Test
    void doesNotReportSuccessForAnInvalidUrlOrFailedBrowserDispatch() {
        space.setCurrentOffer("offer", results::add);
        for (String invalid : List.of("http://example.test/", "https://example.test/?nostrads_offer=$OFFER_ID")) {
            showBid(invalid);
            assertFalse(space.click("offer", opened::add));
        }
        showBid("https://example.test/");
        assertFalse(space.click("offer", link -> { throw new IllegalStateException("Browser unavailable"); }));
        assertTrue(results.isEmpty());
        assertTrue(opened.isEmpty());
        assertTrue(space.click("offer", opened::add));
    }

    private void showBid(String link) {
        AdBidEvent bid = mock(AdBidEvent.class);
        when(bid.getLink()).thenReturn(link);
        space.currentBid = bid;
    }
}
