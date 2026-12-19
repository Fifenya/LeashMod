package fifenya.leash;

import arc.Core;
import arc.graphics.Color;
import arc.scene.ui.layout.Table;
import arc.scene.ui.TextButton;
import arc.scene.ui.Label;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.input.KeyCode;
import arc.math.Mathf;
import mindustry.Vars;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.ui.Styles;

public class LeashUI {
    private static Table currentMenu = null;
    private static Table leashButton = null;
    private static Table settingsDialog = null;

    public static void showMenu(Unit targetUnit, Player targetPlayer, float screenX, float screenY) {
        hideMenu();

        if (targetUnit == null || targetUnit.dead()) return;

        Player localPlayer = Vars.player;
        boolean isSelf = localPlayer != null && localPlayer.unit() == targetUnit;

        Table menu = new Table();
        menu.background(Styles.black6);
        menu.defaults().pad(6);

        String title = targetPlayer != null ? targetPlayer.name() : "Юнит #" + targetUnit.id();
        menu.add("[accent]" + title).padBottom(8).row();

        if (isSelf) {
            TextButton detachAllBtn = new TextButton("Отцепить всех", Styles.cleart);
            detachAllBtn.clicked(() -> {
                LeashManager.detachAll();
                hideMenu();
            });
            menu.add(detachAllBtn).width(220).height(44).row();
        } else {
            boolean isLeashed = LeashManager.isLeashed(targetUnit);

            if (!isLeashed) {
                TextButton attachBtn = new TextButton("Прицепить поводок", Styles.cleart);
                attachBtn.clicked(() -> {
                    LeashManager.requestAttach(targetUnit);
                    hideMenu();
                });
                menu.add(attachBtn).width(220).height(44).row();
            } else {
                TextButton detachBtn = new TextButton("Отцепить поводок", Styles.cleart);
                detachBtn.clicked(() -> {
                    LeashManager.requestDetach(targetUnit);
                    hideMenu();
                });
                menu.add(detachBtn).width(220).height(44).row();
            }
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

        float menuWidth = menu.getWidth();
        float menuHeight = menu.getHeight();
        float screenWidth = Core.graphics.getWidth();
        float screenHeight = Core.graphics.getHeight();

        float finalX = Mathf.clamp(screenX - menuWidth / 2, 0, screenWidth - menuWidth);
        float finalY = Mathf.clamp(screenY - menuHeight, 0, screenHeight - menuHeight);

        menu.setPosition(finalX, finalY);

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

    public static void addLeashButton() {
        if (leashButton != null) return;

        Table table = new Table();
        table.background(Styles.black6);
        table.defaults().pad(4);

        TextButton btn = new TextButton("Поводок", Styles.cleart);
        btn.clicked(() -> {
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
                    LeashManager.requestDetach(nearest);
                    Vars.player.sendMessage("[green]Поводок отцеплен.");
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

        x = Mathf.clamp(x, 0, Core.graphics.getWidth() - table.getWidth());
        y = Mathf.clamp(y, 0, Core.graphics.getHeight() - table.getHeight());

        table.setPosition(x, y);

        table.update(() -> {
            float maxW = Core.graphics.getWidth() - table.getWidth();
            float maxH = Core.graphics.getHeight() - table.getHeight();

            float newX = Mathf.clamp(table.x, 0, maxW);
            float newY = Mathf.clamp(table.y, 0, maxH);

            if (table.x != newX || table.y != newY) {
                table.setPosition(newX, newY);
            }
        });

        Core.scene.add(table);
        leashButton = table;
    }

    private static void makeDraggable(Table table) {
        final float[] lastX = {0}, lastY = {0};
        final boolean[] dragging = {false};

        table.addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button) {
                dragging[0] = true;
                lastX[0] = x;
                lastY[0] = y;
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer) {
                if (!dragging[0]) return;

                float dx = x - lastX[0];
                float dy = y - lastY[0];

                table.setPosition(table.x + dx, table.y + dy);
                LeashConfig.saveButtonPosition(table.x, table.y);
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button) {
                dragging[0] = false;
            }
        });
    }

    public static void showSettings() {
        if (settingsDialog != null) return;

        Table dialog = new Table();
        dialog.background(Styles.black8);
        dialog.defaults().pad(10);

        dialog.add("[accent]Настройки поводка").padBottom(20).row();

        dialog.add("Текстура верёвки:").padBottom(10).row();

        Table skinsTable = new Table();
        skinsTable.defaults().pad(5);

        for (String skin : LeashRope.SKINS) {
            TextButton skinBtn = new TextButton(skin, Styles.cleart);
            String currentSkin = LeashConfig.getRopeSkin();
            if (skin.equals(currentSkin)) {
                skinBtn.setColor(Color.green);
            }

            skinBtn.clicked(() -> {
                LeashConfig.saveRopeSkin(skin);
                LeashManager.updateAllRopeSkins(skin);
                hideSettings();
                showSettings();
            });

            skinsTable.add(skinBtn).width(140).height(40).row();
        }

        dialog.add(skinsTable).row();

        TextButton resetBtn = new TextButton("Сбросить позицию кнопки", Styles.cleart);
        resetBtn.clicked(() -> {
            LeashConfig.saveButtonPosition(-1, -1);
            if (leashButton != null) {
                leashButton.setPosition(Core.graphics.getWidth() - 140, Core.graphics.getHeight() - 60);
            }
        });
        dialog.add(resetBtn).width(220).height(44).padTop(20).row();

        TextButton closeBtn = new TextButton("Закрыть", Styles.cleart);
        closeBtn.clicked(() -> hideSettings());
        dialog.add(closeBtn).width(220).height(44);

        dialog.pack();

        float dialogWidth = dialog.getWidth();
        float dialogHeight = dialog.getHeight();
        float centerX = (Core.graphics.getWidth() - dialogWidth) / 2;
        float centerY = (Core.graphics.getHeight() - dialogHeight) / 2;

        dialog.setPosition(centerX, centerY);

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