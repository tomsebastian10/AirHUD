/**
 * AirHUD - Touchless Gesture Virtual OS
 * Author: Tom Sebastian
 * Register Number: 2117250020487
 */
package com.airhud.ui;

import com.airhud.bridge.LandmarkBridgeClient;
import com.airhud.input.NoOpInputInjector;
import com.airhud.input.SystemInputInjector;
import com.airhud.model.DisplayMode;
import com.airhud.model.TargetMode;
import com.airhud.telemetry.TelemetryLogger;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import javax.swing.AbstractAction;
import javax.swing.ActionMap;
import javax.swing.BorderFactory;
import javax.swing.InputMap;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

/**
 * Main dark-mode Swing window hosting the VirtualOsPanel, plus a dedicated lightweight
 * undecorated corner MiniHudFrame for REAL_DESKTOP mode to avoid XWayland peer-recreation stalls.
 */
public final class AirHudFrame extends JFrame {
    private static final long serialVersionUID = 1L;

    private static final Color BAR_BG = new Color(9, 15, 28);
    private static final Color BTN_BG = new Color(21, 33, 56);
    private static final Color BTN_BORDER = new Color(56, 189, 248, 95);
    private static final Color TEXT_LIGHT = new Color(238, 246, 255);
    private static final Color WARN_AMBER = new Color(245, 158, 11);
    private static final Color LIVE_RED = new Color(248, 113, 113);
    private static final Color SAFE_CYAN = new Color(56, 189, 248);

    private final transient VirtualOsPanel panel;
    private final JFrame miniHudFrame;
    private final transient MiniHudPanel miniHudPanel;

    private final JToggleButton targetToggleBtn;
    private final JToggleButton clutchBtn;
    private final JToggleButton dictateBtn;
    private final JButton displayModeBtn;
    private final JButton touchModeBtn;
    private final JLabel statusBadge;

    private boolean miniModeActive = false;

    public AirHudFrame(LandmarkBridgeClient bridgeClient, TelemetryLogger telemetry) {
        this(bridgeClient, telemetry, new NoOpInputInjector());
    }

    public AirHudFrame(
            LandmarkBridgeClient bridgeClient,
            TelemetryLogger telemetry,
            SystemInputInjector systemInjector
    ) {
        super("AirHUD - Touchless Virtual OS (Tom Sebastian | 2117250020487)");

        this.panel = new VirtualOsPanel(bridgeClient, telemetry, systemInjector);

        JPanel fullOsView = new JPanel(new BorderLayout());
        fullOsView.setBackground(BAR_BG);

        JPanel controlBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 7));
        controlBar.setBackground(BAR_BG);
        controlBar.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(255, 255, 255, 28)));

        this.targetToggleBtn = styleToggle(new JToggleButton("Target: VIRTUAL_OS (G)"));
        this.clutchBtn = styleToggle(new JToggleButton("Clutch: PAUSED (P)"));
        this.displayModeBtn = styleButton(new JButton("Display: Screen Space (A)"));
        this.touchModeBtn = styleButton(new JButton("Touch: Air Pinch (M)"));
        this.dictateBtn = styleToggle(new JToggleButton("Dictate (^D)"));
        JButton calibrateBtn = styleButton(new JButton("Calibrate Z (C)"));
        JButton exportBtn = styleButton(new JButton("Export (E)"));

        this.statusBadge = new JLabel("SAFE: Virtual OS Only");
        this.statusBadge.setFont(new Font("Monospaced", Font.BOLD, 12));
        this.statusBadge.setForeground(SAFE_CYAN);
        this.statusBadge.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 4));

        targetToggleBtn.addActionListener(e -> panel.toggleTargetMode());
        clutchBtn.addActionListener(e -> panel.toggleClutchPaused());
        displayModeBtn.addActionListener(e -> panel.toggleDisplayMode());
        touchModeBtn.addActionListener(e -> panel.toggleTouchMode());
        dictateBtn.addActionListener(e -> panel.toggleVoiceDictation());
        calibrateBtn.addActionListener(e -> panel.calibrateTouchPlane());
        exportBtn.addActionListener(e -> panel.exportTelemetry());

        controlBar.add(targetToggleBtn);
        controlBar.add(clutchBtn);
        controlBar.add(displayModeBtn);
        controlBar.add(touchModeBtn);
        controlBar.add(dictateBtn);
        controlBar.add(calibrateBtn);
        controlBar.add(exportBtn);
        controlBar.add(statusBadge);

        fullOsView.add(controlBar, BorderLayout.NORTH);
        fullOsView.add(panel, BorderLayout.CENTER);
        setContentPane(fullOsView);

        // Dedicated pre-built corner HUD frame (never recreates main frame peers on Wayland/X11)
        this.miniHudFrame = new JFrame("AirHUD Mini HUD");
        this.miniHudFrame.setUndecorated(true);
        this.miniHudFrame.setType(Window.Type.UTILITY);
        this.miniHudFrame.setAlwaysOnTop(true);
        this.miniHudFrame.setResizable(false);
        this.miniHudFrame.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);

        this.miniHudPanel = new MiniHudPanel(
                panel,
                () -> {
                    if (panel.getTargetMode() == TargetMode.REAL_DESKTOP) {
                        panel.toggleTargetMode();
                    }
                },
                () -> miniHudFrame.setState(Frame.ICONIFIED)
        );
        this.miniHudPanel.setFocusable(true);
        this.miniHudFrame.setContentPane(miniHudPanel);
        this.miniHudFrame.pack();

        panel.setOnStatusChange(() -> SwingUtilities.invokeLater(this::onStatusChanged));
        panel.setOnFrameTick(() -> {
            if (miniModeActive) {
                miniHudPanel.repaint();
            }
        });

        syncControls();

        setMinimumSize(new Dimension(980, 680));
        setSize(1280, 720);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                panel.shutdown();
                miniHudFrame.dispose();
                bridgeClient.stop();
                systemInjector.shutdown();
            }
        });

        bindShortcuts(getRootPane());
        bindShortcuts(panel);
        bindShortcuts(miniHudPanel);
    }

    private void onStatusChanged() {
        syncControls();
        boolean shouldMini = panel.getTargetMode() == TargetMode.REAL_DESKTOP;
        if (shouldMini && !miniModeActive) {
            showMiniHud();
        } else if (!shouldMini && miniModeActive) {
            restoreFullVirtualOs();
        }
    }

    private void showMiniHud() {
        miniModeActive = true;
        Rectangle usable = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        int x = usable.x + usable.width - miniHudFrame.getWidth() - 18;
        int y = usable.y + usable.height - miniHudFrame.getHeight() - 18;
        miniHudFrame.setLocation(x, y);

        setVisible(false);
        miniHudFrame.setExtendedState(Frame.NORMAL);
        miniHudFrame.setVisible(true);
        miniHudFrame.toFront();
        miniHudPanel.requestFocusInWindow();
    }

    private void restoreFullVirtualOs() {
        miniModeActive = false;
        miniHudFrame.setVisible(false);
        setAlwaysOnTop(false);
        setExtendedState(Frame.NORMAL);
        setSize(1280, 720);
        setLocationRelativeTo(null);
        setVisible(true);
        toFront();
        panel.requestFocusInWindow();
    }

    private void syncControls() {
        TargetMode tm = panel.getTargetMode();
        boolean isReal = (tm == TargetMode.REAL_DESKTOP);
        boolean paused = panel.isClutchPaused();

        targetToggleBtn.setSelected(isReal);
        targetToggleBtn.setText("Target: " + tm.name() + " (G)");
        targetToggleBtn.setForeground(isReal ? LIVE_RED : TEXT_LIGHT);

        clutchBtn.setEnabled(isReal);
        clutchBtn.setSelected(isReal && !paused);
        clutchBtn.setText(paused ? "Clutch: PAUSED (P / Space)" : "Clutch: LIVE (P / Space)");
        clutchBtn.setForeground(paused ? WARN_AMBER : LIVE_RED);

        DisplayMode dm = panel.getDisplayMode();
        displayModeBtn.setText("Display: " + dm.getLabel() + " (A)");
        displayModeBtn.setForeground(dm != DisplayMode.SCREEN_SPACE ? SAFE_CYAN : TEXT_LIGHT);

        touchModeBtn.setText("Touch: " + panel.getTouchMode().getLabel() + " (M)");

        boolean dictOn = panel.isVoiceDictationActive();
        dictateBtn.setSelected(dictOn);
        dictateBtn.setText(dictOn ? ("Dictate: " + panel.getVoiceDictationStatusLabel()) : "Dictate (^D)");
        dictateBtn.setForeground(dictOn ? (panel.hasVoiceDictationProblem() ? WARN_AMBER : LIVE_RED) : TEXT_LIGHT);

        if (!isReal) {
            String badge = switch (dm) {
                case SPATIAL_VR -> "VR: Fish-Tank 3D Parallax Active";
                case PALM_AR -> "AR: Palm Hologram Active";
                case SCREEN_SPACE -> "SAFE: Virtual OS Only";
            };
            statusBadge.setText(badge);
            statusBadge.setForeground(SAFE_CYAN);
        } else if (paused) {
            statusBadge.setText("⚠ REAL_DESKTOP: PAUSED (Press Space/P to Arm)");
            statusBadge.setForeground(WARN_AMBER);
        } else {
            statusBadge.setText("● REAL_DESKTOP LIVE [" + panel.getSystemInjector().getBackendName() + "]");
            statusBadge.setForeground(LIVE_RED);
        }
    }

    private void bindShortcuts(JComponent target) {
        InputMap im = target.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = target.getActionMap();

        bind(im, am, "toggleTarget", KeyStroke.getKeyStroke(KeyEvent.VK_G, 0), panel::toggleTargetMode);
        bind(im, am, "toggleDisplay", KeyStroke.getKeyStroke(KeyEvent.VK_A, 0), panel::toggleDisplayMode);
        bind(im, am, "toggleClutchP", KeyStroke.getKeyStroke(KeyEvent.VK_P, 0), panel::toggleClutchPaused);
        bind(im, am, "toggleClutchSpace", KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), panel::toggleClutchPaused);
        bind(im, am, "exportTelemetry", KeyStroke.getKeyStroke(KeyEvent.VK_E, 0), panel::exportTelemetry);
        bind(im, am, "toggleMode", KeyStroke.getKeyStroke(KeyEvent.VK_M, 0), panel::toggleTouchMode);
        bind(im, am, "toggleDictate", KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK), panel::toggleVoiceDictation);
        bind(im, am, "calibrateZ", KeyStroke.getKeyStroke(KeyEvent.VK_C, 0), panel::calibrateTouchPlane);
        bind(im, am, "desktop1", KeyStroke.getKeyStroke(KeyEvent.VK_1, 0), () -> panel.switchDesktop(0, "hotkey-1"));
        bind(im, am, "desktop2", KeyStroke.getKeyStroke(KeyEvent.VK_2, 0), () -> panel.switchDesktop(1, "hotkey-2"));
        bind(im, am, "desktop3", KeyStroke.getKeyStroke(KeyEvent.VK_3, 0), () -> panel.switchDesktop(2, "hotkey-3"));
    }

    private static void bind(InputMap im, ActionMap am, String id, KeyStroke stroke, Runnable action) {
        im.put(stroke, id);
        am.put(id, new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(ActionEvent e) {
                action.run();
            }
        });
    }

    private static JButton styleButton(JButton btn) {
        btn.setFocusable(false);
        btn.setBackground(BTN_BG);
        btn.setForeground(TEXT_LIGHT);
        btn.setFont(new Font("SansSerif", Font.BOLD, 12));
        btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BTN_BORDER, 1, true),
                BorderFactory.createEmptyBorder(5, 10, 5, 10)
        ));
        return btn;
    }

    private static JToggleButton styleToggle(JToggleButton btn) {
        btn.setFocusable(false);
        btn.setBackground(BTN_BG);
        btn.setForeground(TEXT_LIGHT);
        btn.setFont(new Font("SansSerif", Font.BOLD, 12));
        btn.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(BTN_BORDER, 1, true),
                BorderFactory.createEmptyBorder(5, 10, 5, 10)
        ));
        return btn;
    }
}
