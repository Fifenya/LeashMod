package fifenya.leash;

import arc.Core;
import arc.util.Log;

public class LeashConfig {
    private static final String KEY_BUTTON_X = "leash-button-x";
    private static final String KEY_BUTTON_Y = "leash-button-y";
    private static final String KEY_ROPE_SKIN = "leash-rope-skin";

    public static float getButtonX() {
        return Core.settings.getFloat(KEY_BUTTON_X, -1f);
    }

    public static float getButtonY() {
        return Core.settings.getFloat(KEY_BUTTON_Y, -1f);
    }

    public static void saveButtonPosition(float x, float y) {
        Core.settings.put(KEY_BUTTON_X, x);
        Core.settings.put(KEY_BUTTON_Y, y);
        Core.settings.forceSave();
    }

    public static String getRopeSkin() {
        return Core.settings.getString(KEY_ROPE_SKIN, "default");
    }

    public static void saveRopeSkin(String skin) {
        Core.settings.put(KEY_ROPE_SKIN, skin);
        Core.settings.forceSave();
    }

    public static boolean hasPosition() {
        return getButtonX() >= 0 && getButtonY() >= 0;
    }
}