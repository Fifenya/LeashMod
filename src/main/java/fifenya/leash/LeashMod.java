package fifenya.leash;

import arc.util.CommandHandler;
import arc.util.Log;
import mindustry.mod.Mod;

public class LeashMod extends Mod {
    @Override
    public void init() {
        LeashManager.init();
        Log.info("[Leash] Мод поводка инициализирован.");
    }

    @Override
    public void registerClientCommands(CommandHandler handler) {
        LeashManager.registerClientCommands(handler);
    }
}