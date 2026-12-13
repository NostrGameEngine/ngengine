/*
 * Copyright (c) 2026, Nostr Game Engine
 * All rights reserved.
 */
package org.ngengine.gui.guix;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.ngengine.gui.HeadlessGuiTestSupport;
import org.ngengine.gui.NGEStyle;

public class NChipTest {

    @Test
    public void changingTextAndMetricsRemeasuresTheSameLabel() {
        HeadlessGuiTestSupport.initialize();
        NChip chip = new NChip("short");
        NLabel label = chip.getLabel();
        chip.setMetrics(32, 4, 3, 2);
        chip.setMinTextWidth(160);
        assertSame(label, chip.getLabel());
        assertTrue(label.getPreferredSize().x >= 160);
        chip.setText("x");
        chip.setMinTextWidth(0);
        assertSame(label, chip.getLabel());
        assertEquals("x", label.getText());
        assertTrue(label.getPreferredSize().x < 160);
    }

    @Test
    public void defaultInsetsKeepContentClearOfFramedPanelEdges() {
        assertEquals(NGEStyle.px(14f), NChip.defaultPaddingX());
        assertEquals(NGEStyle.px(7f), NChip.defaultPaddingY());
    }
}
