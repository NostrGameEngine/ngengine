/**
 * Copyright (c) 2026, Nostr Game Engine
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
 * 
 * #########################################
 * 
 * nge-gui is built and based on Lemur, which is licensed under the BSD 3-Clause License.
 * - Copyright (c) 2012-2026 jMonkeyEngine All rights reserved. 
 * - Copyright (c) 2016-2026, Simsilica, LLC All rights reserved.
 * 
 * https://github.com/jMonkeyEngine-Contributions/Lemur
 */

package org.ngengine.gui.component;

import java.util.*;

import org.ngengine.gui.Axis;
import org.ngengine.gui.FillMode;

import com.jme3.math.Vector3f;
import com.jme3.scene.Node;
import org.ngengine.gui.core.GuiControl;
import org.ngengine.gui.core.GuiLayout;

/**
 *  A layout that manages children on a grid that automatically
 *  resizes to fit the components along the major or minor
 *  axes (row and column be default).  Each row and column is
 *  sized large enough to fit the largest child within that row
 *  or column.
 *
 *  @author    Paul Speed
 */
public class SpringGridLayout extends AbstractGuiComponent
                              implements GuiLayout, Cloneable {
    private GuiControl parent;
    private float scrollOffset;

    /** Translate rows without invalidating the size of the surrounding window. */
    public void setScrollOffset(float offset) {
        if (scrollOffset == offset) return;
        float change = offset - scrollOffset;
        scrollOffset = offset;
        for (Entry entry : lookup.values()) {
            entry.child.move(0, change, 0);
        }
    }
    private Axis mainAxis;
    private Axis minorAxis;
    private Axis altAxis;
    private FillMode mainFill;
    private FillMode minorFill;

    private int rowCount;
    private int columnCount;
    private float[] rowPrefs;
    private float[] colPrefs;
    private float[] rowSizes;
    private float[] colSizes;
    private float[] rowOffsets;
    private float[] colOffsets;

    private Map<Integer,Map<Integer,Entry>> children = new HashMap<Integer, Map<Integer,Entry>>();
    private Map<Node, Entry> lookup = new LinkedHashMap<Node, Entry>();

    private Vector3f lastPreferredSize = new Vector3f();
    private final Vector3f preferredSizeScratch = new Vector3f();
    private final Vector3f childOffsetScratch = new Vector3f();
    private final Vector3f childTranslationScratch = new Vector3f();
    private final Vector3f childSizeScratch = new Vector3f();

    public SpringGridLayout() {
        this(Axis.Y, Axis.X, FillMode.Even, FillMode.Even);
    }

    public SpringGridLayout( Axis mainAxis, Axis minorAxis ) {
        this(mainAxis, minorAxis, FillMode.Even, FillMode.Even); 
    }
    
    public SpringGridLayout( Axis mainAxis, Axis minorAxis, FillMode mainFill, FillMode minorFill ) {
        this.mainAxis = mainAxis;
        this.minorAxis = minorAxis;
        this.mainFill = mainFill;
        this.minorFill = minorFill;

        for( Axis a : Axis.values() ) {
            if( a != mainAxis && a != minorAxis ) {
                this.altAxis = a;
                break;
            }
        }
    }

    public void setFillModes(FillMode mainFill, FillMode minorFill) {
        if (this.mainFill == mainFill && this.minorFill == minorFill) {
            return;
        }
        this.mainFill = mainFill;
        this.minorFill = minorFill;
        invalidate();
    }

    public FillMode getMainFillMode() {
        return mainFill;
    }

    public FillMode getMinorFillMode() {
        return minorFill;
    }

    @Override
    public SpringGridLayout clone() {
        // Easier and better to just instantiate with the proper
        // settings
        SpringGridLayout result = new SpringGridLayout(mainAxis, minorAxis, mainFill, minorFill);
        return result;
    }

    @Override
    protected void invalidate() {
        if( parent != null ) {
            parent.invalidate();
        }
    }

    protected final float getMajor( Vector3f v ) {
        return v.get(mainAxis.index());
    }

    protected final float getMinor( Vector3f v ) {
        return v.get(minorAxis.index());
    }

    protected final float getAlternate( Vector3f v ) {
        return v.get(altAxis.index());
    }

    protected final void setMajor( Vector3f v, float f ) {
        v.set(mainAxis.index(), f);
    }

    protected final void setMinor( Vector3f v, float f ) {
        v.set(minorAxis.index(), f);
    }

    protected final void setAlternate( Vector3f v, float f ) {
        v.set(altAxis.index(), f);
    }

    protected final void addMajor( Vector3f v, float f ) {
        setMajor(v, getMajor(v) + f);
    }

    protected final void addMinor( Vector3f v, float f ) {
        setMinor(v, getMinor(v) + f);
    }

    protected final void addAlternate( Vector3f v, float f ) {
        setAlternate(v, getAlternate(v) + f);
    }

    /**
     *  Recalculates the internal arrays that keep track of the
     *  preferred sizes for each row and collumn.  The preferred
     *  sizes are based on the maximum preferred size of every
     *  component in the row or column.
     *  This returns the "alternate axis" max size for all contained
     *  components.  In a standard row, column setup where rows
     *  are vertical and columns are horizontal, the alternate axis
     *  is depth.
     */
    protected float refreshRowColPrefs() {
        // Find the preferred size for each column
        // and the preferred size for each row.
        // Then add 'em up.
        if( rowPrefs == null || rowPrefs.length != rowCount ) {
            rowPrefs = new float[rowCount];
        } else {
            Arrays.fill(rowPrefs, 0);
        }
        if( colPrefs == null || colPrefs.length != columnCount ) {
            colPrefs = new float[columnCount];
        } else {
            Arrays.fill(colPrefs, 0);
        }

        float maxAlternate = 0;
        for( Entry e : lookup.values() ) {
            Vector3f v = e.getPreferredSize();
            rowPrefs[e.row] = Math.max(rowPrefs[e.row], getMajor(v));
            colPrefs[e.col] = Math.max(colPrefs[e.col], getMinor(v));
            maxAlternate = Math.max(getAlternate(v), maxAlternate);
        }
        return maxAlternate;
    }

    public void calculatePreferredSize( Vector3f size ) {
        float maxAlternate = refreshRowColPrefs();

        lastPreferredSize.set(0,0,0);
        if( mainFill == FillMode.ForcedEven ) {
            // Need to calculate the max size and then multiply
            // by count.  In ForcedEven, all rows will be the
            // same size so the preferred size means that no one
            // has to shrink.
            float max = 0;
            for( float f : rowPrefs ) {
                max = Math.max(max, f);
            }
            addMajor(lastPreferredSize, max * rowCount);
        } else {
            for( float f : rowPrefs ) {
                addMajor(lastPreferredSize, f);
            }
        }

        if( minorFill == FillMode.ForcedEven ) {
            // Need to calculate the max size and then multiply
            // by count
            float max = 0;
            for( float f : colPrefs ) {
                max = Math.max(max, f);
            }
            addMinor(lastPreferredSize, max * columnCount);
        } else {
            for( float f : colPrefs ) {
                addMinor(lastPreferredSize, f);
            }
        }
        addAlternate(lastPreferredSize, maxAlternate);
        size.addLocal(lastPreferredSize);
    }

    protected float weighted(int index, float pref, float totalSize, float totalPref, int count, FillMode fill, Axis axis) {
        switch( fill ) {
            case None:
                return pref;
            case First:
                if( index == 0 ) {
                    return pref + (totalSize - totalPref);
                } else {
                    return pref;
                }
            case Last:
                if( index == count - 1 ) {
                    return pref + (totalSize - totalPref);
                } else {
                    return pref;
                }
            case Even:
                // Even means that they all grow evenly... not
                // that they are forced to be the same size.  So
                // we take the total difference and divide it evenly
                // among the children.
                return pref + (totalSize - totalPref)/count;
            case ForcedEven:
                // ForcedEven means that they are all forced to the
                // same size
                return totalSize/count;
            case Proportional:
                // All children expand proportional to their relation
                // to the overall preferred size.  Bigger components get more
                // share.
                if( totalPref == 0 ) {
                    return totalSize/count;
                }
                float relation = pref / totalPref;
                return relation * totalSize;
        }
        return pref;
    }

    protected void distribute(float[] sizes, float[] prefs, float totalSize, float totalPref, FillMode fill, Axis axis) {
        for( int i = 0; i < sizes.length; i++ ) {
            sizes[i] = weighted(i, prefs[i], totalSize, totalPref, sizes.length, fill, axis);
        }
    }

    public void reshape(Vector3f pos, Vector3f size) {
        // This is somewhat trickier because placement requires
        // knowing all of the rows/cols prior and we don't really
        // process them in order.  Ah... can just precalculate
        // the sizes and positions, I guess.

        // Make sure the preferred-size book-keeping is current. The scratch
        // vector avoids allocating during legitimate revalidation.
        preferredSizeScratch.set(0, 0, 0);
        calculatePreferredSize(preferredSizeScratch);

        if( rowSizes == null || rowSizes.length != rowCount ) {
            rowSizes = new float[rowCount];
            rowOffsets = new float[rowCount];
        }
        if( colSizes == null || colSizes.length != columnCount ) {
            colSizes = new float[columnCount];
            colOffsets = new float[columnCount];
        }
        distribute(rowSizes, rowPrefs, getMajor(size), getMajor(lastPreferredSize), mainFill, mainAxis);

        distribute(colSizes, colPrefs, getMinor(size), getMinor(lastPreferredSize), minorFill, minorAxis);

        float f = 0;
        for( int i = 0; i < rowOffsets.length; i++ ) {
            rowOffsets[i] = f;
            f += rowSizes[i];
        }

        f = 0;
        for( int i = 0; i < colOffsets.length; i++ ) {
            colOffsets[i] = f;
            f += colSizes[i];
        }

        // Now we can process the actual children
        for( Entry e : lookup.values() ) {
            childOffsetScratch.set(0, 0, 0);
            addMajor(childOffsetScratch, rowOffsets[e.row]);
            addMinor(childOffsetScratch, colOffsets[e.col]);
            childOffsetScratch.y *= -1;
            childTranslationScratch.set(pos).addLocal(childOffsetScratch);
            childTranslationScratch.y += scrollOffset;
            e.setTranslation(childTranslationScratch);

            childSizeScratch.set(size);
            setMajor(childSizeScratch, rowSizes[e.row]);
            setMinor(childSizeScratch, colSizes[e.col]);

            e.setSize(childSizeScratch);
        }
    }

    protected Map<Integer, Entry> getRow( int row, boolean create ) {
        Map<Integer, Entry> result = children.get(row);
        if( result == null && create ) {
            result = new HashMap<Integer, Entry>();
            children.put(row, result);
        }
        return result;
    }

    public <T extends Node> T addChild( int row, int column, T n ) {
        if( n != null && n.getControl(GuiControl.class) == null )
            throw new IllegalArgumentException( "Child is not GUI element." );

        // Remove any element that is already at this row/column
        Map<Integer, Entry> rowMap = getRow(row, false);
        Entry existing = rowMap == null ? null : rowMap.get(column);
        Entry previous = lookup.get(n);

        if( existing != null ) {
            remove(existing, false);
        }

        // Remove a previous entry for this node if we've
        // seen it before
        if( previous != null && previous != existing ) {
            remove(previous, false);
        }
        
        // Now we can create our grid cell entry and set it up.
        Entry entry = new Entry(row, column, n);
        rowMap = getRow(row, true);
        rowMap.put(column, entry);
        
        if( n != null ) {
            lookup.put(n, entry);
        }

        rowCount = Math.max(rowCount, row + 1);
        columnCount = Math.max(columnCount, column + 1);

        entry.attach();

        invalidate();
        return n;
    }

    public <T extends Node> T addChild( T n, Object... constraints ) {
        int row = -1;
        int col = -1;
        for( Object o : constraints ) {
            if( !(o instanceof Number) )
                throw new IllegalArgumentException( "Unknown SpringGridLayout constraint:" + o );
            Number num = (Number)o;
            if( row == -1 ) {
                row = num.intValue();
            } else if( col == -1 ) {
                col = num.intValue();
            } else {
                throw new IllegalArgumentException( "Extra constraint not recognized:" + o );
            }
        }

        // If only one number is specified then we will assume
        // that it is the "column" because the row grows by itself
        // as needed.  We will then append this element to the
        // previous row instead of adding a new row.
        if( col == -1 && row != -1 ) {
            col = row;
            row = rowCount == 0 ? 0 : rowCount - 1;
        } else {
            if( row == -1 ) {
                row = rowCount;
            }
            if( col == -1 ) {
                col = getRow(row, true).size();
            }
        }

        // Determine the next natural location
        addChild(row, col, n);
        return n;
    }

    public Node getChild( int row, int column ) {
        Map<Integer, Entry> rowMap = getRow(row, false);
        if( rowMap == null ) {
            return null;
        }
        
        Entry existing = rowMap.get(column);
        if( existing == null ) {
            return null;
        }
        return existing.child;
    }

    public void removeChild( Node n ) {
        // No fast way to do this right now
        Entry entry = lookup.remove(n);
        if( entry != null ) {
            remove(entry);
        }
    }

    public Collection<Node> getChildren() {
        return Collections.unmodifiableSet(lookup.keySet());
    }

    public void clearChildren() {
 
        if( parent != null ) {
            // Need to detach any children
            // Have to make a copy to avoid concurrent mod exceptions
            // now that the containers are smart enough to call remove
            // when detachChild() is called.  A small side-effect.
            // Possibly a better way to do this?  Disable loop-back removal
            // somehow?
            Collection<Entry> entries = new ArrayList<Entry>(lookup.values());    
            for( Entry e : entries ) {
                e.detach();
            }
        }
        
        children.clear();
        lookup.clear();
        children.clear();
        rowCount = 0;
        columnCount = 0;          
        invalidate();
    }

    protected void remove( Entry e ) {
        remove(e, true);
    }

    protected void remove( Entry e, boolean compact ) {
    
        e.detach();

        Map<Integer, Entry> rowMap = getRow(e.row, false);
        if( rowMap == null )
            return;

        rowMap.remove(e.col);

        if( e.child != null ) {
            lookup.remove(e.child);
        }

        if( compact ) {
            compactRows();
        } else {
            recalculateCounts();
        }

        invalidate();
    }

    protected void recalculateCounts() {
        rowCount = 0;
        columnCount = 0;
        for( Entry child : lookup.values() ) {
            if( child.row + 1 > rowCount ) {
                rowCount = child.row + 1;
            }
            if( child.col + 1 > columnCount ) {
                columnCount = child.col + 1;
            }
        }
    }

    protected void compactRows() {
        List<Integer> rows = new ArrayList<Integer>(children.keySet());
        Collections.sort(rows);

        Map<Integer, Map<Integer, Entry>> compacted = new HashMap<Integer, Map<Integer, Entry>>();
        rowCount = 0;
        columnCount = 0;
        for( Integer row : rows ) {
            Map<Integer, Entry> rowMap = children.get(row);
            if( rowMap == null || rowMap.isEmpty() ) {
                continue;
            }

            int newRow = rowCount++;
            Map<Integer, Entry> compactedRow = new HashMap<Integer, Entry>();
            for( Entry child : rowMap.values() ) {
                child.row = newRow;
                compactedRow.put(child.col, child);
                if( child.col + 1 > columnCount ) {
                    columnCount = child.col + 1;
                }
            }
            compacted.put(newRow, compactedRow);
        }

        children = compacted;
    }

    @Override
    public void attach( GuiControl parent ) {
        this.parent = parent;
        Node self = parent.getNode();
        for( Map<Integer, Entry> r : children.values() ) {
            for( Entry e : r.values() ) {
                e.attach();
            }
        }
    }

    @Override
    public void detach( GuiControl parent ) {
        this.parent = null;
        // Have to make a copy to avoid concurrent mod exceptions
        // now that the containers are smart enough to call remove
        // when detachChild() is called.  A small side-effect.
        // Possibly a better way to do this?  Disable loop-back removal
        // somehow?
        Collection<Entry> copy = new ArrayList<Entry>(lookup.values());    
        for( Entry e : copy ) {
            e.detach();
        }
        /*
        for( Map<Integer, Entry> r : children.values() ) {
            for( Entry e : r.values() ) {
                e.detach();
            }
        }*/
    }
    
    @Override
    public String toString() {
        return getClass().getName() + "[mainAxis=" + mainAxis + ", minorAxis=" + minorAxis 
                                    + ", mainFill=" + mainFill + ", minorFill=" + minorFill + "]";  
    }

    protected class Entry {
        int row;
        int col;
        Node child;

        public Entry( int row, int col, Node child ) {
            this.row = row;
            this.col = col;
            this.child = child;
        }
 
        public Vector3f getPreferredSize() {
            if( child == null )
                return new Vector3f(0,0,0);            
            return child.getControl(GuiControl.class).getPreferredSize(); 
        }
        
        public void setTranslation( Vector3f v ) {
            if( child == null )
                return;
            child.setLocalTranslation(v);
        }
        
        public void setSize( Vector3f v ) {
            if( child == null )
                return;
            child.getControl(GuiControl.class).setSize(v);
        }
        
        public void attach() {
            if( child == null )
                return;
            if( parent == null )
                return;
            
            parent.getNode().attachChild(child);
        }
        
        public void detach() {
            if( child == null )
                return;
            if( parent == null )
                return;
            // Detaching from the parent we know prevents
            // accidentally detaching a node that has been
            // reparented without our knowledge
            parent.getNode().detachChild(child);               
        }
    }
}
