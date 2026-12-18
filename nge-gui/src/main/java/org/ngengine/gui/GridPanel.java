/*
 * $Id$
 * 
 * Copyright (c) 2014, Simsilica, LLC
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

import com.jme3.scene.Node;
import org.ngengine.gui.grid.GridModel;
import org.ngengine.gui.component.SpringGridLayout;
import org.ngengine.gui.core.GuiControl;
import org.ngengine.gui.core.VersionedReference;
import org.ngengine.gui.style.ElementId;
import org.ngengine.gui.style.Styles;


/**
 *
 *  @author    Paul Speed
 */
public class GridPanel extends Panel {

    public static final String ELEMENT_ID = "grid";
 
    private GridModel<Panel> model;
    private VersionedReference<GridModel<Panel>> modelRef;
    private SpringGridLayout layout;
    private int visibleRows = 5;
    private int visibleColumns = 5;
    private int row = 0;
    private int column = 0;
    private Float alpha; // for setting to new children
      
    public GridPanel(){
        this( null);
    }
    
    public GridPanel(GridModel<Panel> model ) {
        this(model, new ElementId(ELEMENT_ID));
    }
    
    public GridPanel(GridModel<Panel> model, ElementId elementId) {
        super(elementId);

        this.layout = new SpringGridLayout(Axis.Y, Axis.X, 
                                           FillMode.ForcedEven,
                                           FillMode.ForcedEven);        
        getControl(GuiControl.class).setLayout(layout);
 
       
        setModel(model);          
        applyStyles(GridPanel.class);      
    }


    public void setModel( GridModel<Panel> model ) {
 
        if( this.model == model ) {
            return;
        }
    
        if( this.model != null ) {
            // Clear the old panel
            getControl(GuiControl.class).getLayout().clearChildren();
            this.modelRef = null;
        }
        
        this.model = model;
        
        if( this.model != null ) {
            this.modelRef = model.createReference(); 
            refreshGrid();
        }               
    }

    public GridModel<Panel> getModel() {
        return model;
    }

    public void setRow( int row ) {
        setLocation(row, column);
    }

    public int getRow() {
        return row;
    }

    void showWindow(int first, int count, float offset) {
        if (first != row || visibleRows != count) {
            // Preserve overlapping rows. Rebuilding the whole viewport at a
            // boundary would reload every visible card, icon and text layout.
            Panel[] keep = new Panel[count * visibleColumns];
            for (int i = 0; i < count; i++) {
                for (int j = 0; j < visibleColumns; j++) {
                    keep[i * visibleColumns + j] = getCell(first + i, column + j);
                }
            }
            layout.clearChildren();
            row = first;
            visibleRows = count;
            for (int i = 0; i < count && first + i < model.getRowCount(); i++) {
                for (int j = 0; j < visibleColumns && column + j < model.getColumnCount(); j++) {
                    Panel child = keep[i * visibleColumns + j];
                    if (child == null) {
                        child = model.getCell(first + i, column + j, null);
                        if (child != null && alpha != null && alpha != 1) child.setAlpha(alpha);
                    }
                    layout.addChild(i, j, child);
                }
            }
        }
        layout.setScrollOffset(offset);
    }

    public void setColumn( int column ) {
        setLocation(row, column);
    }

    public int getColumn() {
        return column;
    }
    
    public Panel getCell( int r, int c ) {
        r = r - row;
        c = c - column;
        if( r < 0 || c < 0 || r >= visibleRows || c >= visibleColumns ) {
            return null;
        }
        return (Panel)layout.getChild(r, c); 
    }

    public void setLocation( int row, int column ) {
        if( this.row == row && this.column == column ) {
            return;
        }
        this.row = row;
        this.column = column;
        refreshGrid();
    }

    public void setVisibleSize( int rows, int columns ) {
        this.visibleRows = rows;
        this.visibleColumns = columns;
        getControl(GuiControl.class).getLayout().clearChildren();
        refreshGrid();
    }

    public void setVisibleRows( int rows ) {
        setVisibleSize(rows, visibleColumns);
    }
 
    public int getVisibleRows() {
        return visibleRows;
    }
    
    public void setVisibleColumns( int columns ) {
        setVisibleSize(visibleRows, columns);
    }        

    public int getVisibleColumns() {
        return visibleColumns;
    }

    public void setRowFillMode(FillMode fillMode) {
        layout.setFillModes(fillMode, layout.getMinorFillMode());
    }

    public FillMode getRowFillMode() {
        return layout.getMainFillMode();
    }

    public void setColumnFillMode(FillMode fillMode) {
        layout.setFillModes(layout.getMainFillMode(), fillMode);
    }

    public FillMode getColumnFillMode() {
        return layout.getMinorFillMode();
    }

    public void setAlpha( float alpha, boolean recursive ) {
        this.alpha = alpha;
        super.setAlpha(alpha, recursive);
    }
    
    protected void refreshGrid() {
        if( model == null ) {
            getControl(GuiControl.class).getLayout().clearChildren();
            return;
        }

        for( int r = row; r < row + visibleRows; r++ ) {
            for( int c = column; c < column + visibleColumns; c++ ) {                
                Node existing = layout.getChild(r-row, c-column);
                if( r < 0 || r >= model.getRowCount() || c < 0 || c >= model.getColumnCount() ) {
                    // Out of bounds
                    layout.addChild(null, r-row, c-column);
                } else {
                    Panel child = model.getCell(r, c, (Panel)existing);
                    if( child != existing ) {
                        // Make sure new children pick up the alpha of the container
                        if( alpha != null && alpha != 1 ) {
                            child.setAlpha(alpha);
                        }
                        layout.addChild(child, r-row, c-column);
                    }                    
                }                
            }    
        }    
    }

    @Override
    public void updateLogicalState( float tpf ) {
        super.updateLogicalState(tpf);
 
        if( modelRef.update() ) {
            refreshGrid();
        }
    }
    
    @Override
    public String toString() {
        return getClass().getName() + "[elementId=" + getElementId() + "]";
    }
}
