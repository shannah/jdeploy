package ca.weblite.jdeploy.gui.tabs;

import ca.weblite.jdeploy.gui.util.SwingUtils;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;

/**
 * Shared setup and value handling for the "Java Version" combo box in the project editor.
 *
 * <p>The combo is editable so that users can type a version that isn't in the drop-down
 * (e.g. a newly released Java version). Loading a project never alters its configured
 * {@code javaVersion}: a value that isn't in the list is still shown and saved back unchanged.</p>
 *
 * <p>Values are major versions only, stored as strings.</p>
 */
final class JavaVersionSelector {

    /**
     * Suggested Java major versions, newest first.
     */
    static final String[] SUGGESTED_VERSIONS = {
            "27", "26", "25", "24", "23", "22", "21", "20", "17", "11", "8"
    };

    /**
     * Version selected in a fresh panel before a project is loaded (latest LTS).
     */
    static final String DEFAULT_VERSION = "25";

    private JavaVersionSelector() {
    }

    /**
     * Installs the suggested versions, makes the combo editable and selects the default version.
     */
    static void configure(JComboBox<String> comboBox) {
        comboBox.setModel(new DefaultComboBoxModel<>(SUGGESTED_VERSIONS));
        comboBox.setEditable(true);
        comboBox.setSelectedItem(DEFAULT_VERSION);
    }

    /**
     * Selects the given version, whether or not it is in the suggested list.
     */
    static void setValue(JComboBox<String> comboBox, String version) {
        comboBox.setSelectedItem(version);
        ComboBoxEditor editor = comboBox.getEditor();
        if (editor != null) {
            editor.setItem(version);
        }
    }

    /**
     * Returns the current version, including text typed into the editor but not yet committed.
     * Returns an empty string if nothing is entered.
     */
    static String getValue(JComboBox<String> comboBox) {
        Object value = null;
        if (comboBox.isEditable() && comboBox.getEditor() != null) {
            Component editorComponent = comboBox.getEditor().getEditorComponent();
            if (editorComponent instanceof JTextComponent) {
                value = ((JTextComponent) editorComponent).getText();
            } else {
                value = comboBox.getEditor().getItem();
            }
        }
        if (value == null) {
            value = comboBox.getSelectedItem();
        }
        return value == null ? "" : value.toString().trim();
    }

    /**
     * Returns the value to store in package.json. If the entered version matches the value that
     * was loaded, the loaded value is returned as-is so that an untouched selector writes back
     * exactly what was there (including its JSON type).
     */
    static Object toStoredValue(String enteredVersion, Object loadedValue) {
        if (loadedValue != null && enteredVersion.equals(String.valueOf(loadedValue).trim())) {
            return loadedValue;
        }
        return enteredVersion;
    }

    /**
     * Calls {@code callback} when the selection changes or the user types into the editor.
     */
    static void addChangeListener(JComboBox<String> comboBox, Runnable callback) {
        comboBox.addItemListener(evt -> callback.run());
        if (comboBox.getEditor() != null) {
            Component editorComponent = comboBox.getEditor().getEditorComponent();
            if (editorComponent instanceof JTextComponent) {
                SwingUtils.addChangeListenerTo((JTextComponent) editorComponent, callback);
            }
        }
    }
}
