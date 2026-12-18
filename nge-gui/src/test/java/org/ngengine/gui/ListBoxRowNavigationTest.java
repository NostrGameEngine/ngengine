package org.ngengine.gui;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.ngengine.gui.core.GuiControl;
import org.ngengine.gui.core.VersionedList;
import org.ngengine.gui.nav.FocusTarget;
import org.ngengine.gui.style.ElementId;

class ListBoxRowNavigationTest {
    @Test
    void embeddedControlsAreTheOnlyGamepadStopsEvenAfterRecycling() {
        HeadlessGuiTestSupport.initialize();
        ValueRenderer<String> renderer = new ValueRenderer<>() {
            public void configureStyle(ElementId elementId) {}
            public Panel getView(String row, boolean selected, Panel existing) {
                if (existing != null) return existing;
                Panel panel = new Panel();
                panel.attachChild(new Button(row));
                return panel;
            }
        };
        ListBox<String> list = new ListBox<>(
                new VersionedList<>(List.of("First", "Second", "Third")), renderer, new ElementId("list"));
        list.setVisibleItems(1);
        assertTrue(NGEGui.isFocusable(list, FocusTarget.FOCUS_NAVIGATION));
        list.setNavigateRowContents(true);
        assertFalse(NGEGui.isFocusable(list, FocusTarget.FOCUS_NAVIGATION));
        assertRowMasks(list, 0);
        list.getGridPanel().setRow(1);
        assertRowMasks(list, 1);
    }

    private static void assertRowMasks(ListBox<?> list, int index) {
        Panel cell = list.getGridPanel().getCell(index, 0);
        assertNotNull(cell);
        cell.getControl(GuiControl.class).focusGained();
        assertTrue(NGEGui.isFocusable(cell, FocusTarget.FOCUS_POINTER));
        assertFalse(NGEGui.isFocusable(cell, FocusTarget.FOCUS_NAVIGATION));
        assertTrue(NGEGui.isFocusable(cell.getChild(0), FocusTarget.FOCUS_NAVIGATION));
    }
}
