package org.ngengine.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.ngengine.gui.ListBox.ListAction;
import org.ngengine.gui.core.VersionedList;
import org.ngengine.gui.core.VersionedReference;

public class SelectorTest {

    @Test
    void continuousScrollIncludesPartialRowsAndClampsAfterReplacement() {
        HeadlessGuiTestSupport.initialize();
        ListBox<String> list = new ListBox<>(new VersionedList<>(List.of("One", "Two", "Three")));
        list.setContinuousScroll(250f, row -> 100);
        assertEquals(3, list.getVisibleItems());
        assertEquals(50f, list.getMaxScrollOffset());
        list.setScrollOffset(99);
        assertEquals(50f, list.getScrollOffset());
        list.setModel(new VersionedList<>(List.of("Only")));
        assertEquals(0f, list.getScrollOffset());
        assertEquals(1, list.getVisibleItems());
    }

    @Test
    void wheelScrollMovesWithinAVariableHeightRow() {
        HeadlessGuiTestSupport.initialize();
        ListBox<Integer> list = new ListBox<>(new VersionedList<>(List.of(60, 170, 90, 200)));
        list.setContinuousScroll(200f, Integer::doubleValue);
        Panel second = list.getGridPanel().getCell(1, 0);
        list.scrollWheel(-120);
        list.updateLogicalState(.016f);
        assertEquals(80f, list.getScrollOffset());
        list.setScrollOffset(100);
        assertEquals(2, list.getVisibleItems());
        assertTrue(second != null && second == list.getGridPanel().getCell(1, 0));
        list.setScrollOffset(320);
        assertEquals(1, list.getVisibleItems());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void popupClickCommitsSelectedValueBeforeCollapse() {
        HeadlessGuiTestSupport.initialize();

        TestSelector selector = new TestSelector(
            new VersionedList<>(List.of("1280 x 720", "1600 x 900"))
        );
        VersionedReference<String> selected = selector.createSelectedItemReference();

        selector.getSelectionModel().setSelection(1);
        for (Object command : selector.getListBox().getCommands(ListAction.Click)) {
            ((Command) command).execute(selector.getListBox());
        }

        assertTrue(selected.update());
        assertEquals("1600 x 900", selected.get());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void popupClickCommitsEvenWhenSelectionVersionWasAlreadyObserved() {
        HeadlessGuiTestSupport.initialize();

        TestSelector selector = new TestSelector(
            new VersionedList<>(List.of("1280 x 720", "1600 x 900"))
        );
        VersionedReference<String> selected = selector.createSelectedItemReference();

        selector.getSelectionModel().setSelection(1);
        // Reproduce the detached-popup ordering: another observer sees the
        // selection model change before the popup click command is dispatched.
        assertEquals("1600 x 900", selector.getSelectedItem());
        for (Object command : selector.getListBox().getCommands(ListAction.Click)) {
            ((Command) command).execute(selector.getListBox());
        }

        assertTrue(selected.update());
        assertEquals("1600 x 900", selected.get());
    }

    @Test
    public void selectablePredicateRejectsUnavailableValues() {
        HeadlessGuiTestSupport.initialize();

        Selector<String> selector = new Selector<>(
            new VersionedList<>(List.of("Available", "Locked"))
        );
        selector.setSelectableItemPredicate(value -> !"Locked".equals(value));

        assertTrue(selector.getListBox().isSelectableItem("Available"));
        assertFalse(selector.getListBox().isSelectableItem("Locked"));
        selector.setSelectedItem("Locked");
        assertEquals("Available", selector.getSelectedItem());
    }

    @Test
    public void hoverPreviewDoesNotPublishUntilTheRowIsActivated() {
        HeadlessGuiTestSupport.initialize();

        TestSelector selector = new TestSelector(
            new VersionedList<>(List.of("Windowed", "Fullscreen"))
        );
        VersionedReference<String> selected = selector.createSelectedItemReference();
        selector.previewing = true;
        selector.getSelectionModel().setSelection(1);
        selector.updateLogicalState(0f);

        assertFalse(selected.update());
        assertEquals("Windowed", selected.get());

        for (Object command : selector.getListBox().getCommands(ListAction.Click)) {
            ((Command) command).execute(selector.getListBox());
        }

        assertTrue(selected.update());
        assertEquals("Fullscreen", selected.get());
    }

    @Test
    public void listBoxAutoHidesItsScrollBarOnlyWhenEveryRowFits() {
        HeadlessGuiTestSupport.initialize();

        ListBox<String> list = new ListBox<>(new VersionedList<>(List.of("One", "Two")));
        list.setVisibleItems(2);

        assertTrue(list.isAutoHideScrollBar());
        assertNull(list.getSlider().getParent());

        list.setVisibleItems(1);
        assertEquals(list, list.getSlider().getParent());

        list.setVisibleItems(2);
        list.setAutoHideScrollBar(false);
        assertEquals(list, list.getSlider().getParent());
    }

    private static final class TestSelector extends Selector<String> {
        private boolean previewing;

        private TestSelector(VersionedList<String> model) {
            super(model);
        }

        @Override
        protected void collapse() {
        }

        @Override
        public boolean isExpanded() {
            return previewing || super.isExpanded();
        }
    }

}
