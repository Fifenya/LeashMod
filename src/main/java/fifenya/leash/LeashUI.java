package fifenya.leash;

import arc.Core;
import arc.scene.ui.layout.Table;
import arc.scene.ui.TextButton;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.ui.Styles;

public class LeashUI {
    private static Table currentMenu = null;

    public static void showMenu(Unit targetUnit, Player targetPlayer, float screenX, float screenY) {
        hideMenu();

        if (targetUnit == null || targetUnit.dead()) return;

        Table menu = new Table();
        // Убрали background - таблица будет прозрачной
        menu.defaults().pad(6);

        String title = targetPlayer != null ? targetPlayer.name() : "Юнит #" + targetUnit.id();
        menu.add("[accent]" + title).padBottom(8).row();

        boolean isLeashed = LeashManager.isLeashed(targetUnit);

        if (!isLeashed) {
            TextButton attachBtn = new TextButton("Прицепить поводок", Styles.defaultt);
            attachBtn.clicked(() -> {
                LeashManager.requestAttach(targetUnit);
                hideMenu();
            });
            menu.add(attachBtn).width(220).height(44).row();
        } else {
            TextButton detachBtn = new TextButton("Отцепить поводок", Styles.defaultt);
            detachBtn.clicked(() -> {
                LeashManager.requestDetach(targetUnit);
                hideMenu();
            });
            menu.add(detachBtn).width(220).height(44).row();
        }

        TextButton closeBtn = new TextButton("Закрыть", Styles.defaultt);
        closeBtn.clicked(() -> hideMenu());
        menu.add(closeBtn).width(220).height(44);

        menu.pack();
        menu.setPosition(screenX, screenY);

        menu.update(() -> {
            if (targetUnit.dead() || !targetUnit.isAdded()) {
                hideMenu();
            }
        });

        Core.scene.add(menu);
        currentMenu = menu;
    }

    public static void hideMenu() {
        if (currentMenu != null) {
            currentMenu.remove();
            currentMenu = null;
        }
    }
}