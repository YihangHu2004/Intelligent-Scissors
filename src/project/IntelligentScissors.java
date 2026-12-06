package project;

import javax.swing.*;
import java.awt.*;
import java.io.File;

/**
 * Application entry point for the Intelligent Scissors demo.
 *
 *   java -cp out project.IntelligentScissors            opens an empty window (drop or open an image)
 *   java -cp out project.IntelligentScissors photo.png  opens photo.png directly
 */
public class IntelligentScissors {
    public static void main(String[] args) {
        // macOS: menu in the system menu bar, a dark title bar to match the window.
        System.setProperty("apple.laf.useScreenMenuBar", "true");
        System.setProperty("apple.awt.application.name", "Intelligent Scissors");
        System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua");
        System.setProperty("awt.useSystemAAFontSettings", "on"); // smoother text on Linux

        SwingUtilities.invokeLater(() -> {
            UIManager.put("ToolTip.background", new Color(0x2A2F36));
            UIManager.put("ToolTip.foreground", Theme.TEXT);
            UIManager.put("ToolTip.border", BorderFactory.createEmptyBorder(5, 8, 5, 8));
            ToolTipManager.sharedInstance().setInitialDelay(400);

            MainWindow window = new MainWindow();
            window.setVisible(true);
            if (args.length > 0) window.open(new File(args[0]));
        });
    }
}
