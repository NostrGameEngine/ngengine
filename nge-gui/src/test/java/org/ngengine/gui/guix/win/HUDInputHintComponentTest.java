package org.ngengine.gui.guix.win;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.jme3.input.KeyInput;
import com.jme3.input.Keyboard;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.ngengine.gui.HeadlessGuiTestSupport;
import org.ngengine.gui.guix.NChip;

class HUDInputHintComponentTest {

    @Test
    void hintChangesAreCoalescedAndKeepTheirStyledWidget() throws Exception {
        HeadlessGuiTestSupport.initialize();
        HUDInputHintComponent hints = new HUDInputHintComponent();
        Keyboard keyboard = new Keyboard() {
            @Override
            public String getButtonIconPath(int key) {
                return null;
            }
        };
        NHud hud = new NHud();
        var update = HUDInputHintComponent.class.getDeclaredMethod("updateHud", NHud.class);
        update.setAccessible(true);

        hints.setInputHint(keyboard, KeyInput.KEY_E, "Connect");
        hints.showInputHintsForDevice(keyboard);
        assertTrue(chips(hud).isEmpty());
        update.invoke(hints, hud);
        NChip chip = chips(hud).get(0);
        var label = chip.getLabel();

        hints.setInputHint(keyboard, KeyInput.KEY_E, "Cut");
        hints.setInputHint(keyboard, KeyInput.KEY_E, "Disconnect");
        assertEquals("Connect", label.getText());
        update.invoke(hints, hud);
        assertEquals(List.of(chip), chips(hud));
        assertSame(label, chip.getLabel());
        assertEquals("Disconnect", label.getText());

        NHud replacement = new NHud();
        update.invoke(hints, replacement);
        assertTrue(chips(hud).isEmpty());
        assertEquals(List.of(chip), chips(replacement));
    }

    private static List<NChip> chips(NHud hud) {
        List<NChip> result = new ArrayList<>();
        hud.getBottomLeft().depthFirstTraversal(spatial -> {
            if (spatial instanceof NChip) result.add((NChip) spatial);
        });
        return result;
    }
}
