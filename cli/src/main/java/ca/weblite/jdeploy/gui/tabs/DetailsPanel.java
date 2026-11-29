package ca.weblite.jdeploy.gui.tabs;

import ca.weblite.jdeploy.gui.services.PublishingCoordinator;
import ca.weblite.jdeploy.gui.util.SwingUtils;
import com.jgoodies.forms.layout.CellConstraints;
import com.jgoodies.forms.layout.FormLayout;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.awt.event.ActionListener;
import java.io.File;
import org.json.JSONObject;

import static ca.weblite.jdeploy.PathUtil.fromNativePath;

public class DetailsPanel {
    
    private JFrame parentFrame;
    private File projectDirectory;
    
    @SuppressWarnings("unchecked")
    public DetailsPanel() {
        JavaVersionSelector.configure(javaVersion);
        initJdkProviderListener();
        updateJbrVariantVisibility();
    }
    
    private JPanel panel1;
    private JTextField jarFile;
    private JComboBox javaVersion;
    private Object loadedJavaVersion;
    private JCheckBox requiresJavaFX;
    private JCheckBox requiresFullJDK;
    private JButton selectJarFile;
    private JTextField homepage;
    private JButton verifyButton;
    private JTextField repositoryUrl;
    private JTextField repositoryDirectory;
    private JPanel root;
    private JComboBox jdkProvider;
    private JComboBox jbrVariant;
    
    private ActionListener changeListener;
    private JLabel jbrVariantLabel;

    public void setParentFrame(JFrame frame) {
        this.parentFrame = frame;
        initSelectJarFileListener();
    }

    public void setProjectDirectory(File projectDirectory) {
        this.projectDirectory = projectDirectory;
    }

    public JPanel getRoot() {
        return root;
    }

    public JTextField getJarFile() {
        return jarFile;
    }

    public JComboBox getJavaVersion() {
        return javaVersion;
    }

    public JCheckBox getRequiresJavaFX() {
        return requiresJavaFX;
    }

    public JCheckBox getRequiresFullJDK() {
        return requiresFullJDK;
    }

    public JButton getSelectJarFile() {
        return selectJarFile;
    }

    public JTextField getHomepage() {
        return homepage;
    }

    public JButton getVerifyButton() {
        return verifyButton;
    }

    public JTextField getRepositoryUrl() {
        return repositoryUrl;
    }

    public JTextField getRepositoryDirectory() {
        return repositoryDirectory;
    }

    public JComboBox getJdkProvider() {
        return jdkProvider;
    }

    public JComboBox getJbrVariant() {
        return jbrVariant;
    }

    public void load(JSONObject packageJSON) {
        if (packageJSON == null) {
            return;
        }

        // Load repository info
        if (packageJSON.has("repository")) {
            Object repoObj = packageJSON.get("repository");
            if (repoObj instanceof JSONObject) {
                JSONObject repo = (JSONObject) repoObj;
                if (repo.has("url")) {
                    repositoryUrl.setText(repo.getString("url"));
                }
                if (repo.has("directory")) {
                    repositoryDirectory.setText(repo.getString("directory"));
                }
            } else if (repoObj instanceof String) {
                repositoryUrl.setText((String) repoObj);
            }
        }
        
        if (packageJSON.has("homepage")) {
            homepage.setText(packageJSON.getString("homepage"));
        }
        
        // Load jdeploy object fields
        if (packageJSON.has("jdeploy")) {
            JSONObject jdeploy = packageJSON.getJSONObject("jdeploy");
            
            if (jdeploy.has("jar")) {
                jarFile.setText(jdeploy.getString("jar"));
            }
            
            if (jdeploy.has("javafx")) {
                requiresJavaFX.setSelected(jdeploy.getBoolean("javafx"));
            }
            
            if (jdeploy.has("jdk")) {
                requiresFullJDK.setSelected(jdeploy.getBoolean("jdk"));
            }
            
            if (jdeploy.has("javaVersion")) {
                loadedJavaVersion = jdeploy.get("javaVersion");
                JavaVersionSelector.setValue(javaVersion, String.valueOf(loadedJavaVersion));
            } else {
                loadedJavaVersion = null;
            }
            
            if (jdeploy.has("jdkProvider")) {
                String provider = jdeploy.getString("jdkProvider");
                if ("jbr".equals(provider)) {
                    jdkProvider.setSelectedItem("JetBrains Runtime (JBR)");
                } else {
                    jdkProvider.setSelectedItem("Auto (Recommended)");
                }
            } else {
                jdkProvider.setSelectedItem("Auto (Recommended)");
            }
            
            if (jdeploy.has("jbrVariant")) {
                String variant = jdeploy.getString("jbrVariant");
                if ("jcef".equals(variant)) {
                    jbrVariant.setSelectedItem("JCEF");
                } else {
                    jbrVariant.setSelectedItem("Default");
                }
            } else {
                jbrVariant.setSelectedItem("Default");
            }
        }
        
        updateJbrVariantVisibility();
    }

    public void save(JSONObject packageJSON) {
        if (packageJSON == null) {
            return;
        }

        // Save repository info
        if (!homepage.getText().trim().isEmpty()) {
            packageJSON.put("homepage", homepage.getText().trim());
        } else {
            packageJSON.remove("homepage");
        }
        
        String repoUrl = repositoryUrl.getText().trim();
        String repoDir = repositoryDirectory.getText().trim();
        if (!repoUrl.isEmpty() || !repoDir.isEmpty()) {
            JSONObject repo = new JSONObject();
            if (!repoUrl.isEmpty()) {
                repo.put("url", repoUrl);
            }
            if (!repoDir.isEmpty()) {
                repo.put("directory", repoDir);
            }
            packageJSON.put("repository", repo);
        } else {
            packageJSON.remove("repository");
        }
        
        // Ensure jdeploy object exists
        if (!packageJSON.has("jdeploy")) {
            packageJSON.put("jdeploy", new JSONObject());
        }
        
        JSONObject jdeploy = packageJSON.getJSONObject("jdeploy");
        
        // Save jdeploy fields
        if (!jarFile.getText().trim().isEmpty()) {
            jdeploy.put("jar", jarFile.getText().trim());
        } else {
            jdeploy.remove("jar");
        }
        
        jdeploy.put("javafx", requiresJavaFX.isSelected());
        if (!requiresJavaFX.isSelected()) {
            jdeploy.remove("javafx");
        }
        
        jdeploy.put("jdk", requiresFullJDK.isSelected());
        if (!requiresFullJDK.isSelected()) {
            jdeploy.remove("jdk");
        }
        
        @SuppressWarnings("unchecked")
        String selectedVersion = JavaVersionSelector.getValue(javaVersion);
        if (!selectedVersion.isEmpty()) {
            jdeploy.put("javaVersion", JavaVersionSelector.toStoredValue(selectedVersion, loadedJavaVersion));
        }
        
        Object selectedProvider = jdkProvider.getSelectedItem();
        boolean isJbrProvider = "JetBrains Runtime (JBR)".equals(selectedProvider);
        
        if (isJbrProvider) {
            jdeploy.put("jdkProvider", "jbr");
            // Only save jbrVariant if JDK Provider is JBR
            Object selectedVariant = jbrVariant.getSelectedItem();
            if ("JCEF".equals(selectedVariant)) {
                jdeploy.put("jbrVariant", "jcef");
            } else {
                jdeploy.remove("jbrVariant");
            }
        } else {
            jdeploy.remove("jdkProvider");
            jdeploy.remove("jbrVariant");
        }
    }

    public void addChangeListener(ActionListener listener) {
        this.changeListener = listener;
        SwingUtils.addChangeListenerTo(homepage, this::fireChangeEvent);
        SwingUtils.addChangeListenerTo(repositoryUrl, this::fireChangeEvent);
        SwingUtils.addChangeListenerTo(repositoryDirectory, this::fireChangeEvent);
        SwingUtils.addChangeListenerTo(jarFile, this::fireChangeEvent);
        
        requiresJavaFX.addItemListener(evt -> fireChangeEvent());
        requiresFullJDK.addItemListener(evt -> fireChangeEvent());
        JavaVersionSelector.addChangeListener(javaVersion, this::fireChangeEvent);
        jdkProvider.addItemListener(evt -> {
            if (evt.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                fireChangeEvent();
            }
        });
        jbrVariant.addItemListener(evt -> fireChangeEvent());
    }

    private void fireChangeEvent() {
        if (changeListener != null) {
            changeListener.actionPerformed(new java.awt.event.ActionEvent(this, 0, "changed"));
        }
    }

    private void updateJbrVariantVisibility() {
        if (jdkProvider == null || jbrVariant == null) {
            return;
        }

        String selected = (String) jdkProvider.getSelectedItem();
        boolean isJbr = "JetBrains Runtime (JBR)".equals(selected);

        jbrVariant.setVisible(isJbr);
        
        if (jbrVariantLabel != null) {
            jbrVariantLabel.setVisible(isJbr);
        }

        // Trigger parent layout update
        Container parent = jbrVariant.getParent();
        if (parent != null) {
            parent.revalidate();
            parent.repaint();
        }
    }

    private void initJdkProviderListener() {
        if (jdkProvider != null) {
            jdkProvider.addItemListener(evt -> {
                if (evt.getStateChange() == java.awt.event.ItemEvent.SELECTED) {
                    updateJbrVariantVisibility();
                }
            });
        }
    }

    private void initSelectJarFileListener() {
        if (selectJarFile == null || parentFrame == null || projectDirectory == null) {
            return;
        }

        selectJarFile.addActionListener(evt -> {
            FileDialog dlg = new FileDialog(parentFrame, "Select jar file", FileDialog.LOAD);
            
            // Set initial directory
            if (jarFile.getText().isEmpty()) {
                dlg.setDirectory(projectDirectory.getAbsolutePath());
            } else {
                File currJar = new File(jarFile.getText());
                if (currJar.exists()) {
                    dlg.setDirectory(currJar.getAbsoluteFile().getParentFile().getAbsolutePath());
                } else {
                    dlg.setDirectory(projectDirectory.getAbsolutePath());
                }
            }
            
            // Filter for .jar files
            dlg.setFilenameFilter((dir, name) -> name.endsWith(".jar"));
            dlg.setVisible(true);
            
            File[] selected = dlg.getFiles();
            if (selected.length == 0) {
                return;
            }
            
            File absDirectory = projectDirectory.getAbsoluteFile();
            File selectedJarFile = selected[0].getAbsoluteFile();
            
            // Validate that jar is within project directory
            if (!selectedJarFile.getAbsolutePath().startsWith(absDirectory.getAbsolutePath())) {
                JOptionPane.showMessageDialog(
                        parentFrame,
                        "Jar file must be in the same directory as the package.json file, or a subdirectory thereof",
                        "Invalid JAR Location",
                        JOptionPane.ERROR_MESSAGE
                );
                return;
            }
            
            // Validate jar has Main-Class manifest entry
            PublishingCoordinator.ValidationResult jarValidation = new PublishingCoordinator(null, null).validateJar(selectedJarFile);
            if (!jarValidation.isValid()) {
                JOptionPane.showMessageDialog(
                        parentFrame,
                        jarValidation.getErrorMessage(),
                        "Invalid JAR File",
                        JOptionPane.ERROR_MESSAGE
                );
                return;
            }
            
            // Update jarFile field with relative path
            String relativePath = selectedJarFile.getAbsolutePath().substring(absDirectory.getAbsolutePath().length() + 1);
            jarFile.setText(fromNativePath(relativePath));
            
            // Fire change event
            if (changeListener != null) {
                changeListener.actionPerformed(new java.awt.event.ActionEvent(this, 0, "changed"));
            }
        });
    }

    {
        // GUI initializer generated by IntelliJ IDEA GUI Designer
        // >>> IMPORTANT!! <<<
        // DO NOT EDIT OR ADD ANY CODE HERE!
        $$$setupUI$$$();
    }

    /**
     * Method generated by IntelliJ IDEA GUI Designer
     * >>> IMPORTANT!! <<<
     * DO NOT edit this method OR call it in your code!
     *
     * @noinspection ALL
     */
    private void $$$setupUI$$$() {
        CellConstraints cc = new CellConstraints();
        root = new JPanel();
        root.setLayout(new BorderLayout(0, 0));
        root.setPreferredSize(new Dimension(640, 500));
        root.setBorder(BorderFactory.createTitledBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10), null, TitledBorder.DEFAULT_JUSTIFICATION, TitledBorder.DEFAULT_POSITION, null, null));
        final JPanel panel4 = new JPanel();
        panel4.setLayout(new FormLayout("fill:max(d;4px):noGrow,left:4dlu:noGrow,fill:d:grow,left:4dlu:noGrow,fill:max(d;4px):noGrow", "center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow,top:4dlu:noGrow,center:max(d;4px):noGrow"));
        root.add(panel4, BorderLayout.CENTER);
        jarFile = new JTextField();
        panel4.add(jarFile, cc.xy(3, 1, CellConstraints.FILL, CellConstraints.DEFAULT));
        final JLabel label1 = new JLabel();
        label1.setText("JAR File");
        panel4.add(label1, cc.xy(1, 1));
        final JLabel label2 = new JLabel();
        label2.setText("Java Version");
        panel4.add(label2, cc.xy(1, 3));
        javaVersion = new JComboBox();
        final DefaultComboBoxModel defaultComboBoxModel1 = new DefaultComboBoxModel();
        defaultComboBoxModel1.addElement("27");
        defaultComboBoxModel1.addElement("26");
        defaultComboBoxModel1.addElement("25");
        defaultComboBoxModel1.addElement("24");
        defaultComboBoxModel1.addElement("23");
        defaultComboBoxModel1.addElement("22");
        defaultComboBoxModel1.addElement("21");
        defaultComboBoxModel1.addElement("20");
        defaultComboBoxModel1.addElement("17");
        defaultComboBoxModel1.addElement("11");
        defaultComboBoxModel1.addElement("8");
        javaVersion.setModel(defaultComboBoxModel1);
        javaVersion.setEditable(true);
        panel4.add(javaVersion, cc.xy(3, 3));
        requiresJavaFX = new JCheckBox();
        requiresJavaFX.setText("Requires JavaFX");
        panel4.add(requiresJavaFX, cc.xy(3, 5));
        requiresFullJDK = new JCheckBox();
        requiresFullJDK.setText("Requires Full JDK");
        panel4.add(requiresFullJDK, cc.xy(3, 7));
        final JLabel label3 = new JLabel();
        label3.setText("JDK Provider");
        panel4.add(label3, cc.xy(1, 9));
        jdkProvider = new JComboBox();
        final DefaultComboBoxModel defaultComboBoxModel2 = new DefaultComboBoxModel();
        defaultComboBoxModel2.addElement("Auto (Recommended)");
        defaultComboBoxModel2.addElement("JetBrains Runtime (JBR)");
        jdkProvider.setModel(defaultComboBoxModel2);
        panel4.add(jdkProvider, cc.xy(3, 9));
        final JLabel label4 = new JLabel();
        label4.setText("JBR Variant");
        panel4.add(label4, cc.xy(1, 11));
        jbrVariant = new JComboBox();
        final DefaultComboBoxModel defaultComboBoxModel3 = new DefaultComboBoxModel();
        defaultComboBoxModel3.addElement("Default");
        defaultComboBoxModel3.addElement("JCEF");
        jbrVariant.setModel(defaultComboBoxModel3);
        panel4.add(jbrVariant, cc.xy(3, 11));
        jbrVariantLabel = label4;
        final JLabel label5 = new JLabel();
        label5.setText("Homepage");
        panel4.add(label5, cc.xy(1, 13));
        selectJarFile = new JButton();
        selectJarFile.setText("Select...");
        panel4.add(selectJarFile, cc.xy(5, 1));
        homepage = new JTextField();
        panel4.add(homepage, cc.xy(3, 13, CellConstraints.FILL, CellConstraints.DEFAULT));
        verifyButton = new JButton();
        verifyButton.setText("Verify");
        panel4.add(verifyButton, cc.xy(5, 13));
        final JLabel label6 = new JLabel();
        label6.setText("Repository");
        panel4.add(label6, cc.xy(1, 15));
        repositoryUrl = new JTextField();
        panel4.add(repositoryUrl, cc.xy(3, 15, CellConstraints.FILL, CellConstraints.DEFAULT));
        final JLabel label7 = new JLabel();
        label7.setText("Directory:");
        panel4.add(label7, cc.xy(1, 17));
        repositoryDirectory = new JTextField();
        panel4.add(repositoryDirectory, cc.xy(3, 19, CellConstraints.FILL, CellConstraints.DEFAULT));
    }

    /**
     * @noinspection ALL
     */
    public JComponent $$$getRootComponent$$$() {
        return root;
    }

}
