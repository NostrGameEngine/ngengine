package org.ngengine.gui;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Restore the style and its logical viewport after a test installs a window theme. */
public final class GuiStyleScope implements AfterEachCallback {
    private final String previousStyle = NGEGui.getStyles().getDefaultStyle();
    private final float width = NGEStyle.vw(100f);
    private final float height = NGEStyle.vh(100f);

    @Override
    public void afterEach(ExtensionContext context) {
        if (NGEStyle.vw(100f) != width || NGEStyle.vh(100f) != height) {
            NGEStyle.install(width, height);
        }
        NGEGui.getStyles().setDefaultStyle(previousStyle);
    }
}
