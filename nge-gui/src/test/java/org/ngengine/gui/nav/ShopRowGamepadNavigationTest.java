package org.ngengine.gui.nav;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import com.jme3.scene.Node;
import org.junit.jupiter.api.Test;
import org.ngengine.gui.Button;
import org.ngengine.gui.HeadlessGuiTestSupport;
import org.ngengine.gui.ListBox;
import org.ngengine.gui.Panel;
import org.ngengine.gui.ValueRenderer;
import org.ngengine.gui.core.GuiControl;
import org.ngengine.gui.core.VersionedList;
import org.ngengine.gui.style.ElementId;

class ShopRowGamepadNavigationTest {
    @Test
    void gamepadFocusScrollsPartialAndOffscreenRowsAndBuysTheFocusedProduct() {
        HeadlessGuiTestSupport.initialize();
        List<String> purchases = new ArrayList<>();
        ListBox<String> list = new ListBox<>(
                new VersionedList<>(List.of("first", "second", "locked", "fourth")), new ValueRenderer<>() {
                public void configureStyle(ElementId elementId) {}
                public Panel getView(String row, boolean selected, Panel existing) {
                    Card card = existing instanceof Card ? (Card) existing : new Card(purchases);
                    card.item = row;
                    card.buy.setEnabled(!row.equals("locked"));
                    return card;
                }
            }, new ElementId("list"));
        list.setContinuousScroll(150, ignored -> 100);
        list.setNavigateRowContents(true);
        list.setSelectableItemPredicate(item -> !item.equals("locked"));
        Node root = new Node("test root");
        root.attachChild(list);
        NavigatorLayer layer = new NavigatorLayer(root, visitor ->
                list.getControl(GuiControl.class).getNavigatorListeners().stream().allMatch(visitor), null);
        layer.setEnabled(true);
        layer.focus(((Card) list.getGridPanel().getCell(0, 0)).buy);

        layer.navigate(TraversalDirection.Down);
        assertEquals(50f, list.getScrollOffset(), "second row was only half visible");
        assertSame(((Card) list.getGridPanel().getCell(1, 0)).buy, layer.getFocus());
        layer.navigate(TraversalDirection.Down);
        assertEquals(250f, list.getScrollOffset(), "scroll to fourth, skipping unavailable third");
        assertSame(((Card) list.getGridPanel().getCell(3, 0)).buy, layer.getFocus());
        layer.action(true);
        layer.action(false);
        assertEquals(List.of("fourth"), purchases, "activate exactly one displayed item");

        layer.navigate(TraversalDirection.Up);
        assertEquals(100f, list.getScrollOffset());
        assertSame(((Card) list.getGridPanel().getCell(1, 0)).buy, layer.getFocus());
        layer.navigate(TraversalDirection.Up);
        assertEquals(0f, list.getScrollOffset());
        assertSame(((Card) list.getGridPanel().getCell(0, 0)).buy, layer.getFocus());
    }

    private static final class Card extends Panel {
        final Button buy = new Button("Buy");
        String item;

        Card(List<String> purchases) {
            buy.addClickCommands(button -> purchases.add(item));
            attachChild(buy);
        }
    }
}
