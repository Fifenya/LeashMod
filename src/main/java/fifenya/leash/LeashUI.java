package fifenya.leash;

import arc.Core;
import arc.graphics.Color;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.ui.Styles;

public class LeashUI {
    private static Table currentMenu = null;
    private static Table leashButton = null;
    private static Table settingsDialog = null;
    private static boolean dragSuppress = false;

    public static void showMenu(Unit targetUnit, Player targetPlayer, float screenX, float screenY) {
        hideMenu();

        if (targetUnit == null || targetUnit.dead()) return;

        Player localPlayer = Vars.player;
        boolean isSelf = localPlayer != null && localPlayer.unit() == targetUnit;
        boolean leashed = LeashManager.isLeashed(targetUnit);
        boolean owner = LeashManager.amOwner(targetUnit);

        Table menu = new Table();
        menu.background(Styles.black6);
        menu.defaults().pad(6);

        String title = targetPlayer != null ? targetPlayer.name() : "Юнит #" + targetUnit.id();
        menu.add("[accent]" + title).padBottom(8).row();

        if (leashed) {
            menu.add("[lightgray]Владелец: [accent]" + LeashManager.ownerNameOf(targetUnit)
                    + " [lightgray](" + LeashManager.skinNameOf(targetUnit) + ")").row();
            menu.add(LeashManager.isLocked(targetUnit)
                    ? "[scarlet]Движение ограничено"
                    : "[green]Движение свободно").row();
        }

        if (isSelf) {
            TextButton detachMineBtn = new TextButton("Отцепить все мои", Styles.cleart);
            detachMineBtn.clicked(() -> {
                LeashManager.detachMine();
                hideMenu();
            });
            menu.add(detachMineBtn).width(220).height(44).row();
        } else if (!leashed) {
            TextButton attachBtn = new TextButton("Прицепить поводок", Styles.cleart);
            attachBtn.clicked(() -> {
                LeashManager.requestAttach(targetUnit);
                hideMenu();
            });
            menu.add(attachBtn).width(220).height(44).row();
        } else if (owner) {
            TextButton lockBtn = new TextButton(LeashManager.isLocked(targetUnit)
                    ? "Разрешить движение" : "Ограничить движение", Styles.cleart);
            lockBtn.clicked(() -> {
                LeashManager.requestToggleLock(targetUnit);
                hideMenu();
            });
            menu.add(lockBtn).width(220).height(44).row();

            TextButton detachBtn = new TextButton("Отцепить поводок", Styles.cleart);
            detachBtn.clicked(() -> {
                LeashManager.requestDetach(targetUnit);
                hideMenu();
            });
            menu.add(detachBtn).width(220).height(44).row();
        }

        TextButton settingsBtn = new TextButton("Настройки", Styles.cleart);
        settingsBtn.clicked(() -> {
            hideMenu();
            showSettings();
        });
        menu.add(settingsBtn).width(220).height(44).row();

        TextButton closeBtn = new TextButton("Закрыть", Styles.cleart);
        closeBtn.clicked(() -> hideMenu());
        menu.add(closeBtn).width(220).height(44);

        menu.pack();

        float screenWidth = Core.graphics.getWidth();
        float screenHeight = Core.graphics.getHeight();
        float finalX = Mathf.clamp(screenX - menu.getWidth() / 2, 0, screenWidth - menu.getWidth());
        float finalY = Mathf.clamp(screenY - menu.getHeight(), 0, screenHeight - menu.getHeight());
        menu.setPosition(finalX, finalY);

        menu.update(() -> {
            if (targetUnit.dead() || !targetUnit.isAdded()) hideMenu();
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

    public static void addLeashButton() {
        if (leashButton != null) return;

        Table table = new Table();
        table.background(Styles.black6);
        table.defaults().pad(4);

        TextButton btn = new TextButton("Поводок", Styles.cleart);
        btn.clicked(() -> {
            if (dragSuppress) return;

            if (Vars.player != null) {
                Unit owner = Vars.player.unit();
                if (owner == null) {
                    Vars.player.sendMessage("[scarlet]Вы должны управлять юнитом.");
                    return;
                }

                Unit nearest = LeashManager.findNearestUnit(owner, 240f);
                if (nearest == null) {
                    Vars.player.sendMessage("[scarlet]Нет целей поблизости.");
                    return;
                }

                if (LeashManager.isLeashed(nearest)) {
                    if (LeashManager.amOwner(nearest)) {
                        LeashManager.requestDetach(nearest);
                        Vars.player.sendMessage("[green]Поводок отцеплен.");
                    } else {
                        Vars.player.sendMessage("[scarlet]Это чужой поводок.");
                    }
                } else {
                    LeashManager.requestAttach(nearest);
                    Vars.player.sendMessage("[green]Поводок прицеплен к " + LeashManager.describe(nearest));
                }
            }
        });

        table.add(btn).width(120).height(40);
        table.pack();

        makeDraggable(table);

        float x = LeashConfig.hasPosition() ? LeashConfig.getButtonX() : Core.graphics.getWidth() - 140;
        float y = LeashConfig.hasPosition() ? LeashConfig.getButtonY() : Core.graphics.getHeight() - 60;

        x = Mathf.clamp(x, 0, Math.max(0, Core.graphics.getWidth() - table.getWidth()));
        y = Mathf.clamp(y, 0, Math.max(0, Core.graphics.getHeight() - table.getHeight()));
        table.setPosition(x, y);

        table.update(() -> {
            table.visible = Vars.state.isGame();

            float maxW = Math.max(0, Core.graphics.getWidth() - table.getWidth());
            float maxH = Math.max(0, Core.graphics.getHeight() - table.getHeight());
            float newX = Mathf.clamp(table.x, 0, maxW);
            float newY = Mathf.clamp(table.y, 0, maxH);
            if (table.x != newX || table.y != newY) table.setPosition(newX, newY);
        });

        try {
            Vars.ui.hudGroup.addChild(table);
        } catch (Throwable t) {
            Core.scene.add(table);
        }

        leashButton = table;
    }

    private static void makeDraggable(Table table) {
        final float[] last = {0, 0};
        final float[] moved = {0};

        table.addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                last[0] = x;
                last[1] = y;
                moved[0] = 0;
                dragSuppress = false;
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer) {
                float dx = x - last[0];
                float dy = y - last[1];
                last[0] = x;
                last[1] = y;
                moved[0] += Math.abs(dx) + Math.abs(dy);

                if (moved[0] > 8f) {
                    dragSuppress = true;
                    table.setPosition(table.x + dx, table.y + dy);
                }
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
                if (dragSuppress) LeashConfig.saveButtonPosition(table.x, table.y);
            }
        });
    }

    public static void showSettings() {
        if (settingsDialog != null) return;

        Table dialog = new Table();
        dialog.background(Styles.black8);
        dialog.defaults().pad(10);

        dialog.add("[accent]Настройки поводка").padBottom(10).row();
        dialog.add("[lightgray]Стиль применяется только к вашим поводкам.").padBottom(4).row();
        dialog.add("[lightgray]Поводок на вас окрашен в стиль его владельца.").padBottom(10).row();

        Table skinsTable = new Table();
        skinsTable.defaults().pad(5);

        String currentSkin = LeashConfig.getRopeSkin();

        for (int i = 0; i < LeashRope.SKINS.length; i++) {
            final int idx = i;
            String skin = LeashRope.SKINS[i];
            TextButton skinBtn = new TextButton(skin, Styles.cleart);
            if (skin.equals(currentSkin)) skinBtn.setColor(Color.green);

            skinBtn.clicked(() -> {
                LeashManager.setMySkin(idx);
                hideSettings();
                showSettings();
            });

            skinsTable.add(skinBtn).width(140).height(40).row();
        }

        dialog.add(skinsTable).row();

        boolean shorten = LeashConfig.getLockShorten();
        TextButton lockLenBtn = new TextButton(shorten
                ? "Ограничение укорачивает поводок: ВКЛ"
                : "Ограничение укорачивает поводок: ВЫКЛ", Styles.cleart);
        lockLenBtn.clicked(() -> {
            LeashManager.setLockShorten(!LeashConfig.getLockShorten());
            hideSettings();
            showSettings();
        });
        dialog.add(lockLenBtn).width(280).height(44).padTop(10).row();

        TextButton resetBtn = new TextButton("Сбросить позицию кнопки", Styles.cleart);
        resetBtn.clicked(() -> {
            LeashConfig.saveButtonPosition(-1, -1);
            if (leashButton != null) {
                leashButton.setPosition(Core.graphics.getWidth() - 140, Core.graphics.getHeight() - 60);
            }
        });
        dialog.add(resetBtn).width(220).height(44).padTop(10).row();

        TextButton closeBtn = new TextButton("Закрыть", Styles.cleart);
        closeBtn.clicked(() -> hideSettings());
        dialog.add(closeBtn).width(220).height(44);

        dialog.pack();
        dialog.setPosition((Core.graphics.getWidth() - dialog.getWidth()) / 2,
                (Core.graphics.getHeight() - dialog.getHeight()) / 2);

        Core.scene.add(dialog);
        settingsDialog = dialog;
    }

    public static void hideSettings() {
        if (settingsDialog != null) {
            settingsDialog.remove();
            settingsDialog = null;
        }
    }
}