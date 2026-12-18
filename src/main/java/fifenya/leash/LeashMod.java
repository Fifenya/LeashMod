package fifenya.leash;

import arc.Events;
import arc.util.Log;
import mindustry.game.EventType.ServerLoadEvent;
import mindustry.mod.BaseMod;

public class LeashMod extends BaseMod {
    @Override
    public void init() {
        LeashManager.init();

        Events.on(ServerLoadEvent.class, e -> {
            LeashManager.onServerLoad();
        });

        Log.info("[Leash] Мод поводка инициализирован.");
    }
}