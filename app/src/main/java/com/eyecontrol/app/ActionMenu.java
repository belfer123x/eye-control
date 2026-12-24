package com.eyecontrol.app;

import android.accessibilityservice.AccessibilityService;

import com.eyecontrol.app.core.MenuLayout;
import com.eyecontrol.app.core.Panel;

/** What the phone needs besides taps: back, home, recent apps and so on. */
public class ActionMenu implements PanelHost.Content {
    /** What the service does for the menu. */
    public interface Actions {
        void closeMenu();

        void system(int globalAction);

        void armLongPress();

        void recenter();

        void pause();
    }

    private final Actions actions;

    public ActionMenu(Actions actions) {
        this.actions = actions;
    }

    @Override
    public Panel layout(int w, int h, float density) {
        return MenuLayout.menu(w, h, density);
    }

    @Override
    public void onKey(Panel.Key key) {
        actions.closeMenu(); // first, so the action works on the app and a failure can't leave it open
        switch (key.id) {
            case "back": actions.system(AccessibilityService.GLOBAL_ACTION_BACK); break;
            case "home": actions.system(AccessibilityService.GLOBAL_ACTION_HOME); break;
            case "recents": actions.system(AccessibilityService.GLOBAL_ACTION_RECENTS); break;
            case "notifications": actions.system(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS); break;
            case "quick": actions.system(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS); break;
            case "long_press": actions.armLongPress(); break;
            case "recenter": actions.recenter(); break;
            case "pause": actions.pause(); break;
            default: break; // close
        }
    }
}
