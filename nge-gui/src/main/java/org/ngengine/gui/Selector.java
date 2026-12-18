/*
 * $Id$
 *
 * Copyright (c) 2020, Simsilica, LLC
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 * 1. Redistributions of source code must retain the above copyright
 *    notice, this list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright
 *    notice, this list of conditions and the following disclaimer in
 *    the documentation and/or other materials provided with the
 *    distribution.
 *
 * 3. Neither the name of the copyright holder nor the names of its
 *    contributors may be used to endorse or promote products derived
 *    from this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS
 * "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT
 * LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS
 * FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE
 * COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT,
 * INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION)
 * HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT,
 * STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED
 * OF THE POSSIBILITY OF SUCH DAMAGE.
 */

package org.ngengine.gui;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.logging.Logger;

import com.jme3.math.Vector2f;
import com.jme3.math.Vector3f;
import com.jme3.scene.Spatial;

import org.ngengine.gui.core.*;
import org.ngengine.gui.component.*;
import org.ngengine.gui.list.*;
import org.ngengine.gui.nav.FocusListener;
import org.ngengine.gui.nav.FocusTarget;
import org.ngengine.gui.nav.PopupHandler;
import org.ngengine.gui.nav.ScrollDirection;
import org.ngengine.gui.style.*;
import org.ngengine.gui.value.DefaultValueRenderer;


/**
 *  A GUI element that presents a value and a drop down for selecting
 *  a different value.
 *
 *  @author    Paul Speed
 */
public class Selector<T> extends Panel {

    static Logger log = Logger.getLogger(Selector.class.getName());

    public static final String ELEMENT_ID = "selector";
    public static final String CONTAINER_ID = "container";
    public static final String EXPANDER_ID = "down.button";

    private BorderLayout layout;

    private ValueRenderer<T> valueRenderer;
    private ListBox<T> listBox;
    private Panel view;
    private Button expander;
    private Container popup; // because it won't look good with the default list background

    private ClickListener clickListener = new ClickListener();
    private ReshapeListener reshapeListener = new ReshapeListener();
    private AutoCloseListener autoCloseListener = new AutoCloseListener(); 

    private boolean expanded;
    private int maximumVisibleItems;
    private long expandedFrames;
    private PopupHandler expandedPopupHandler;

    private VersionedReference<Integer> selectionRef;
    private VersionedHolder<T> selectedItem = new VersionedHolder<>();
    private VersionedReference<List<T>> modelRef;

    public Selector() {
        this( new VersionedList<T>()); 
    }
 

    public Selector( VersionedList<T> model, Function<? super T, String> stringTransform ) {
        this( model,
                new DefaultValueRenderer<T>(new ElementId(ELEMENT_ID).child("item"), stringTransform),
                new SelectionModel(), new ElementId(ELEMENT_ID));
    }

    public Selector( VersionedList<T> model, ValueRenderer<T> renderer ) {
        this( model, renderer, new ElementId(ELEMENT_ID));
    }

    public Selector(VersionedList<T> model) {
        this( model, new ElementId(ELEMENT_ID));
    }

    public Selector(VersionedList<T> model, ElementId elementId ) {
        this( model, null, new SelectionModel(), elementId);
    }

    public Selector( VersionedList<T> model, ValueRenderer<T> renderer, ElementId elementId ) {
        this( model, renderer, new SelectionModel(), elementId);
    }

    protected Selector( VersionedList<T> model, ValueRenderer<T> valueRenderer, SelectionModel selection, ElementId elementId) {
        super(elementId.child(CONTAINER_ID));

        // For now we will internally use a ListBox for the drop down part.
        // I think any problems we have with this are actually ListBox problems
        // and so may work themselves out in the end.  For example, it would be
        // nice to have a scroll bar only when required.

        // We create it here to share it with the ListBox because we will
        // need to render the element for display.
        if( valueRenderer == null ) {
            // Create a default one
            valueRenderer = new DefaultValueRenderer<>(elementId.child("item"));
        } else  {
            valueRenderer.configureStyle(elementId.child("item"));
        }
        this.valueRenderer = valueRenderer;

        this.listBox = new ListBox<>( model, valueRenderer, elementId.child("list"));
        listBox.getControl(GuiControl.class).setFocusable(FocusTarget.FOCUS_POINTER);
        listBox.setSelectionModel(selection);
        listBox.addCommands(ListBox.ListAction.Click, new SelectListener());
        this.modelRef = listBox.getModel().createReference();
        this.selectionRef = listBox.getSelectionModel().createSelectionReference();
        boundSelection();
        selectedItem.setObject(getSelectedListValue());

        this.layout = new BorderLayout();
        getControl(GuiControl.class).setLayout(layout);


        this.popup = new Container( new BorderLayout(), elementId.child("popup"));
        popup.addChild(listBox, BorderLayout.Position.Center);
        popup.getControl(GuiControl.class).addUpdateListener(autoCloseListener);

        this.expander = new Button(name+"Expander", elementId.child(EXPANDER_ID));
        expander.addClickCommands(clickListener);

        layout.addChild(BorderLayout.Position.East, expander);

        resetView();
        applyStyles(Selector.class);
    }


    public VersionedList<T> getModel() {
        return listBox.getModel();
    }

    public void setModel( VersionedList<T> model ) {
        listBox.setModel(model);
        this.modelRef = model.createReference();
        boundSelection();
    }

    public void setSelectionModel( SelectionModel selectionModel ) {
        listBox.setSelectionModel(selectionModel);
        this.selectionRef = listBox.getSelectionModel().createSelectionReference();
        boundSelection();
    }

    public SelectionModel getSelectionModel() {
        return listBox.getSelectionModel();
    }

    public void setValueRenderer( ValueRenderer<T> valueRenderer ) {
        if( this.valueRenderer == valueRenderer ) {
            return;
        }
        this.valueRenderer = valueRenderer;
        listBox.setCellRenderer(valueRenderer);
        resetView();
    }

    public ValueRenderer<T> getValueRenderer() {
        return valueRenderer;
    }

    public ListBox<T> getListBox() {
        return listBox;
    }

    public void setSelectableItemPredicate(Predicate<? super T> predicate) {
        listBox.setSelectableItemPredicate(predicate);
        boundSelection();
        updateSelection();
    }

    public Predicate<? super T> getSelectableItemPredicate() {
        return listBox.getSelectableItemPredicate();
    }

    public Button getExpanderButton() {
        return expander;
    }

    public Container getPopupContainer() {
        return popup;
    }

    @StyleAttribute(value="maximumVisibleItems", lookupDefault=false)
    public void setMaximumVisibleItems( int count ) {
        if( this.maximumVisibleItems == count ) {
            return;
        }
        this.maximumVisibleItems = count;
    }

    public int getMaximumVisibleItems() {
        return maximumVisibleItems;
    }

    public void setSelectedItem( T item ) {
        int i = listBox.getModel().indexOf(item);
        if( i < 0 ) {
            log.warning("No item in list:" + item);
            listBox.getSelectionModel().clear();
        } else if( !listBox.isSelectableItem(item) ) {
            return;
        } else {
            listBox.getSelectionModel().setSelection(i);

            // A direct setter is an explicit commit even while the popup is
            // open. Pointer focus changes inside the list are handled as a
            // temporary preview until activation.
            commitListSelection();
        }
    }

    public T getSelectedItem() {
        updateSelection();
        return selectedItem.getObject();
    }

    public VersionedReference<T> createSelectedItemReference() {
        return selectedItem.createReference();
    }

    /**
     *  Attempts to make sure that the selected item is always in range.
     */
    protected void boundSelection() {
        Integer i = listBox.getSelectionModel().getSelection();
        if( i == null ) {
            if( !listBox.getModel().isEmpty() ) {
                listBox.getSelectionModel().setSelection(0);
            }
        } else if( i >= listBox.getModel().size() ) {
            // clamp it
            listBox.getSelectionModel().setSelection(listBox.getModel().size()-1);
        }
    }

    protected void updateSelection() {
        if( isExpanded() ) {
            // ListBox follows pointer focus so that hovered rows can be
            // highlighted. Do not publish that temporary selection through
            // the Selector value reference until the row is activated.
            selectionRef.update();
            return;
        }
        // Even if our selection index hasn't moved the model may have
        // changed and invalidated our actual selection value.  This 
        // is extra work we need to do because of the keeping of codependent
        // state and this may not be the last of it.
        if( selectionRef.update() || modelRef.needsUpdate() ) {        
            Integer i = selectionRef.get();
            if( i == null ) {
                selectedItem.setObject(null);
            } else {
                // Clamp it in range
                i = Math.min(i, listBox.getModel().size()-1);
                i = Math.max(i, 0);
                selectedItem.setObject(listBox.getModel().get(i));
            }
            resetView();
        }
    }

    /**
     * Commits the value currently selected by the popup list immediately.
     *
     * <p>The popup is detached from the selector hierarchy while it is open.
     * Pointer focus processing can therefore consume the selection model
     * version before the closed selector gets another logical update. Reading
     * the list value directly here keeps both the public value reference and
     * the rendered closed view in sync with the row that was clicked.</p>
     */
    protected void commitListSelection() {
        selectedItem.setObject(getSelectedListValue());
        selectionRef.update();
        resetView();
    }

    @Override
    public void updateLogicalState( float tpf ) {
        if( expanded ) {
            expandedFrames++;
        }
        super.updateLogicalState(tpf);
        if( modelRef.update() ) {
            boundSelection();

            // Don't try to fix the selection if the selectionRef is already
            // out of date.  It's quite possible that it's already accurate
            // with the latest list model and trying to move the selection
            // will end up reverting it.
            if( !selectionRef.needsUpdate() ) {
                // Make sure that the selected item is pointing to
                // something that exists or the proper item if it has moved.
                T item = null;
                Integer i = selectionRef.get();
                if( i != null ) {
                    item = listBox.getModel().get(i);
                }
                if( !Objects.equals(item, selectedItem.getObject()) ) {
                    // See whether it's gone or just moved
                    int newIndex = listBox.getModel().indexOf(selectedItem.getObject());
                    if( newIndex < 0 ) {
                        // It's gone... so we need to reassert the current
                        // selection
                        listBox.getSelectionModel().clear();
                        listBox.getSelectionModel().setSelection(i);
                    } else {
                        // Else it's just moved
                        listBox.getSelectionModel().setSelection(newIndex);
                    }
                }
            }
        }
        updateSelection();
    }

    public void setExpanded( boolean b ) {
        if( this.expanded == b ) {
            return;
        }
        if( b ) {
            expand();
        } else {
            collapse();
        }
    }

    public boolean isExpanded() {
        return expanded;
    }

    protected void resetView() {
        Panel newView = valueRenderer.getView(getSelectedListValue(), false, view);
        if( newView != view ) {
            // Transfer the click listener
            if (newView != null) {
                newView.getControl(GuiControl.class).setFocusable(FocusTarget.FOCUS_POINTER);
                newView.addFocusListener(clickListener);
            }
            if(view!=null) view.removeFocusListener(clickListener);
    

            this.view = newView;
            layout.addChild(view, BorderLayout.Position.Center);
        }
    }

    protected T getSelectedListValue() {
        Integer i = listBox.getSelectionModel().getSelection();
        if( i == null ) {
            return null;
        }
        if( i >= listBox.getModel().size() ) {
            i = 0;
        }
        return listBox.getModel().get(i);
    }

    protected int calculateListSize() {
        int size = listBox.getModel().size();
        if( maximumVisibleItems != 0 ) {
            size = Math.min(maximumVisibleItems, size);
        }
        // Either way, we should make sure that we don't fall off the
        // bottom or sides of the screen.
        // We'll guess the size from the view
        Vector2f guiSize =NGEGui.get(this).getPopupHandler().getGuiSize();
        int maxSize = (int)(guiSize.y / view.getSize().y);
        maxSize = Math.max(maxSize, 3); // always show at least 3 items
        size = Math.min(size, maxSize);

        return size;
    }

    protected Vector3f calculatePopupLocation( Vector3f screen ) {
        Vector3f loc = NGEGui.get(this).getPopupHandler().screenToGui(screen); 
        Vector3f pref = popup.getPreferredSize();
        Vector2f guiSize =NGEGui.get(this).getPopupHandler().getGuiSize();
        loc.x = Math.min(loc.x, guiSize.x - pref.x);
        // y grows down in Lemur
        loc.y = Math.max(loc.y, pref.y);
        return loc;
    }

    protected void expand() {
        GuiContext context = NGEGui.get(this);
        if (context == null) {
            return;
        }
        PopupHandler handler = context.getPopupHandler();
        listBox.setVisibleItems(calculateListSize());
        popup.setLocalTranslation(calculatePopupLocation(getWorldTranslation().clone()));

        // Make sure we keep it on screen even if it resizes itself
        popup.getControl(GuiControl.class).addListener(reshapeListener);

        expandedPopupHandler = handler;
        handler.showPopup(popup, new Command<PopupHandler>() {
                        public void execute( PopupHandler state ) {
                            collapse();
                        }
                    });

        expandedFrames = 0;
        autoCloseListener.updatedFrames = 0;

        this.expanded = true;
        // Open on the selected row when it is visible, not the list shell.
        Integer selected = listBox.getSelectionModel().getSelection();
        if (selected != null) {
            Panel cell = listBox.getGridPanel().getCell(selected, 0);
            if (cell != null && NGEGui.isFocusable(cell, FocusTarget.FOCUS_NAVIGATION)) {
                context.getNavigator().focus(cell);
            }
        }
    }

    protected void collapse() {
        // Keep the handler used by expand(): the owning selector may already
        // have been detached by a window transition when this runs.
        PopupHandler state = expandedPopupHandler;
        expandedPopupHandler = null;
        this.expanded = false;
        restoreCommittedListSelection();
        if (state == null) {
            GuiContext context = NGEGui.get(this);
            state = context != null ? context.getPopupHandler() : null;
        }
        if( state != null && state.isPopup(popup) ) {
            state.closePopup(popup);
        }
        popup.getControl(GuiControl.class).removeListener(reshapeListener);
    }

    private void restoreCommittedListSelection() {
        T committed = selectedItem.getObject();
        int index = listBox.getModel().indexOf(committed);
        if (index >= 0 && listBox.isSelectableItem(committed)) {
            listBox.getSelectionModel().setSelection(index);
        }
    }

    private class ClickListener  implements FocusListener, Command<Button> {
 
 

        @Override
        public void focusGained(Spatial target) {
            
        }

        @Override
        public void focusLost(Spatial target) {
             
        }

        @Override
        public void focusAction(Spatial target, boolean pressed) {
            if(pressed)expand();
        }

        @Override
        public void focusScrollUpdate(Spatial target,  ScrollDirection dir, double value) {
          
        }

        @Override
        public void execute(Button source) {
            if(expanded) collapse();
            else expand();
        }
    }

    private class SelectListener implements Command<ListBox> {
        public void execute( ListBox list ) {
            // The list lives in a detached popup. Once it is collapsed it may
            // no longer receive another logical update, so commit the selected
            // value and refresh the closed selector before removing the popup.
            commitListSelection();
            collapse();
        }
    }

    private class ReshapeListener extends AbstractGuiControlListener {

        @Override
        public void reshape( GuiControl source, Vector3f pos, Vector3f size ) {
            // Note: reshape() is about the layout within the container
            // and not its position on screen... so moving the popup isn't
            // really a recursive operation.
            //Vector3f world = popup.getLocalTranslation();
            // I'm pretty sure the above is a bug because we even called it 'world'
            // but there are times when the world and local translations will be
            // different, even for a popup directly in the GUI node.
            Vector3f world = popup.getWorldTranslation();
            Vector3f loc = calculatePopupLocation(world);
            popup.setLocalTranslation(loc);
        }
    }
 
    /**
     *  Listens to the update of the popup so we can count frames.  If
     *  the popup frames become greater than the selector frames then we
     *  guess that the selector has been removed from the scene and we
     *  are still popped up. 
     */   
    private class AutoCloseListener implements GuiUpdateListener {
        private long updatedFrames = 0;
            
        public void guiUpdate( GuiControl source, float tpf ) {
            updatedFrames++;
            if( updatedFrames > expandedFrames ) {
                log.warning("Auto-closing left-open selector.");
                // The selector was removed from the scene without anything
                // being selected in the popup... so we'll close.
                collapse();
            }
        }
    }
}


