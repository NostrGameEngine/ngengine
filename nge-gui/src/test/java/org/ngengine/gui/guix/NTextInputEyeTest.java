package org.ngengine.gui.guix;

import org.ngengine.gui.HeadlessGuiTestSupport;
import org.ngengine.gui.TextField;
import static org.junit.Assert.*;
import org.junit.Test;

public class NTextInputEyeTest {
    @Test public void revealKeepsTheSameFieldAndCurrentTextThenRemasksIt() {
        HeadlessGuiTestSupport.initialize();
        NTextInput input = new NTextInput();
        input.setSingleLine(true);
        input.setIsSecretInput(true);
        TextField field = input.inputField;
        // Edit the live field, not the NTextInput's cached value.
        field.setText("DummyTest42");
        assertEquals("***********", field.getDisplayText());

        input.showBtn.click();
        assertSame(field, input.inputField);
        assertEquals("DummyTest42", field.getDisplayText());
        assertEquals("DummyTest42", input.getText());

        input.showBtn.click();
        assertSame(field, input.inputField);
        assertEquals("***********", field.getDisplayText());
        assertEquals("DummyTest42", input.getText());
    }

    @Test public void unrelatedRepaintKeepsPendingFieldEdits() {
        HeadlessGuiTestSupport.initialize();
        NTextInput input = new NTextInput();
        input.setIsSecretInput(true);
        input.inputField.setText("DummyTest42");
        input.setPreferredWidth(120f);
        assertEquals("DummyTest42", input.getText());
    }
}
