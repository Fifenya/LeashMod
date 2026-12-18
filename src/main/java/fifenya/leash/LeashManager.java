package fifenya.leash;

import arc.Events;
import arc.Time;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.math.Mathf;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType.Trigger;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;

import java.util.concurrent.ConcurrentHashMap;

public final class LeashManager {
    public static final float MAX_LENGTH = 80f;
    public static final float MIN_LENGTH = 12f;

    private static final ConcurrentHashMap<String, LeashData> leashes = new ConcurrentHashMap<>();

    private static boolean initialized = false;
    private static boolean commandsRegistered = false;

    private LeashManager() {
    }

    public static void init() {
        if (initialized) return;

        initialized = true;

        Events.run(Trigger.update, LeashManager::update);
        Events.run(Trigger.draw, LeashManager::draw);
    }

    public static void onServerLoad() {
        commandsRegistered = false;
        registerCommands();
    }

    public static void registerCommands() {
        if (commandsRegistered) return;
        if (Vars.netServer == null || Vars.netServer.commands == null) return;

        commandsRegistered = true;

        try {
            Vars.netServer.commands.register(
                    "leash",
                    "<target|nearest> [radius]",
                    "Прицепить поводок к игроку или юниту",
                    (Player player, String[] args) -> {
                        if (player == null) return;

                        if (args == null || args.length == 0) {
                            player.sendMessage("[scarlet]Использование: /leash <имя|ид|nearest> [радиус]");
                            return;
                        }

                        Unit owner = ownerUnitOf(player);
                        if (owner == null) {
                            player.sendMessage("[scarlet]Вы должны управлять юнитом.");
                            return;
                        }

                        Unit target;
                        String query = args[0];

                        if (query.equalsIgnoreCase("nearest") || query.equalsIgnoreCase("near")) {
                            float radius = 240f;

                            if (args.length > 1) {
                                try {
                                    radius = Float.parseFloat(args[1]);
                                } catch (NumberFormatException ignored) {
                                }
                            }

                            final float r = radius;
                            final Unit[] best = new Unit[1];
                            final float[] bestDist = {Float.MAX_VALUE};

                            Groups.unit.each(u -> {
                                if (u == owner || u.dead()) return;

                                float d = Mathf.dst(u.x, u.y, owner.x, owner.y);

                                if (d <= r && d < bestDist[0]) {
                                    bestDist[0] = d;
                                    best[0] = u;
                                }
                            });

                            target = best[0];
                        } else {
                            target = findTarget(query);
                        }

                        if (target == null || target == owner || target.dead()) {
                            player.sendMessage("[scarlet]Цель не найдена.");
                            return;
                        }

                        attach(target, owner);
                        player.sendMessage("[green]Поводок прицеплен к " + describe(target));
                    }
            );

            Vars.netServer.commands.register(
                    "unleash",
                    "<target|all>",
                    "Отцепить поводок",
                    (Player player, String[] args) -> {
                        if (player == null) return;

                        if (args == null || args.length == 0) {
                            player.sendMessage("[scarlet]Использование: /unleash <цель|all>");
                            return;
                        }

                        if (args[0].equalsIgnoreCase("all")) {
                            leashes.clear();
                            player.sendMessage("[green]Все поводки отцеплены.");
                            return;
                        }

                        Unit target = findTarget(args[0]);

                        if (target == null) {
                            player.sendMessage("[scarlet]Цель не найдена.");
                            return;
                        }

                        String key = keyFor(target);

                        if (leashes.remove(key) != null) {
                            player.sendMessage("[green]Поводок отцеплен от " + describe(target));
                        } else {
                            player.sendMessage("[scarlet]Эта цель не была на поводке.");
                        }
                    }
            );

            Log.info("[Leash] Команды /leash и /unleash зарегистрированы.");
        } catch (Throwable t) {
            Log.err("[Leash] Не удалось зарегистрировать команды: " + t);
        }
    }

    private static void update() {
        registerCommands();

        if (Vars.state == null || !Vars.state.isGame()) return;

        // Клиент не авторитетен: логику поводка выполняет сервер или одиночная игра.
        if (Vars.net != null && Vars.net.client()) return;

        leashes.values().removeIf(data -> {
            Unit target = resolveUnit(data.targetPlayerId, data.targetUnitId);
            Unit owner = resolveUnit(data.ownerPlayerId, data.ownerUnitId);

            if (target == null || owner == null || target.dead() || owner.dead() || !target.isAdded() || !owner.isAdded()) {
                return true;
            }

            // Жёсткая привязка: цель стоит рядом с владельцем и не может двигаться сама.
            target.x = owner.x + data.offsetX;
            target.y = owner.y + data.offsetY;
            target.vel.setZero();

            // Периодически синхронизируем позицию для клиентов.
            if (Vars.net != null && Vars.net.server() && Time.frame % 3 == 0) {
                target.snapSync();
            }

            return false;
        });
    }

    private static void draw() {
        if (Vars.headless || Vars.state == null || !Vars.state.isGame()) return;

        Draw.color(Color.orange);

        for (LeashData data : leashes.values()) {
            Unit target = resolveUnit(data.targetPlayerId, data.targetUnitId);
            Unit owner = resolveUnit(data.ownerPlayerId, data.ownerUnitId);

            if (target != null && owner != null && !target.dead() && !owner.dead()) {
                Draw.line(target.x, target.y, owner.x, owner.y);
            }
        }

        Draw.reset();
    }

    public static void attach(Unit target, Unit owner) {
        if (target == null || owner == null || target == owner || target.dead() || owner.dead()) {
            return;
        }

        LeashData data = new LeashData();
        data.key = keyFor(target);

        Player targetPlayer = playerByUnit(target);
        Player ownerPlayer = playerByUnit(owner);

        data.targetPlayerId = targetPlayer != null ? targetPlayer.id() : -1;
        data.ownerPlayerId = ownerPlayer != null ? ownerPlayer.id() : -1;

        data.targetUnitId = target.id();
        data.ownerUnitId = owner.id();

        float dx = target.x - owner.x;
        float dy = target.y - owner.y;
        float len = Mathf.len(dx, dy);

        if (len < MIN_LENGTH) {
            dx = -MIN_LENGTH;
            dy = 0f;
        } else if (len > MAX_LENGTH) {
            float scale = MAX_LENGTH / len;
            dx *= scale;
            dy *= scale;
        }

        data.offsetX = dx;
        data.offsetY = dy;

        leashes.put(data.key, data);
    }

    private static Unit ownerUnitOf(Player player) {
        if (player == null) return null;

        Unit unit = player.unit();

        if (unit != null && !unit.dead()) {
            return unit;
        }

        return null;
    }

    private static Unit findTarget(String query) {
        if (query == null || query.isEmpty()) return null;

        // Сначала ищем игрока по нику.
        Player byName = Groups.player.find(p -> query.equalsIgnoreCase(p.name()));

        if (byName != null) {
            Unit u = byName.unit();

            if (u != null && !u.dead()) {
                return u;
            }
        }

        // Затем пробуем численный ID: игрока или юнита.
        try {
            int id = Integer.parseInt(query);

            Player byPlayerId = Groups.player.find(p -> p.id() == id);

            if (byPlayerId != null) {
                Unit u = byPlayerId.unit();

                if (u != null && !u.dead()) {
                    return u;
                }
            }

            Unit byUnitId = Groups.unit.find(u -> u.id() == id);

            if (byUnitId != null && !byUnitId.dead()) {
                return byUnitId;
            }
        } catch (NumberFormatException ignored) {
        }

        return null;
    }

    private static Unit resolveUnit(int playerId, int unitId) {
        if (playerId != -1) {
            Player p = Groups.player.find(pl -> pl.id() == playerId);

            if (p != null) {
                Unit u = p.unit();

                if (u != null && !u.dead()) {
                    return u;
                }
            }
        }

        if (unitId != -1) {
            Unit u = Groups.unit.find(un -> un.id() == unitId);

            if (u != null && !u.dead()) {
                return u;
            }
        }

        return null;
    }

    private static Player playerByUnit(Unit unit) {
        if (unit == null) return null;

        return Groups.player.find(p -> p.unit() == unit);
    }

    private static String keyFor(Unit unit) {
        Player p = playerByUnit(unit);

        if (p != null) {
            return "p:" + p.id();
        }

        return "u:" + unit.id();
    }

    private static String describe(Unit unit) {
        Player p = playerByUnit(unit);

        if (p != null) {
            return "игроку " + p.name();
        }

        return "юниту #" + unit.id();
    }

    private static final class LeashData {
        String key;

        int targetPlayerId = -1;
        int ownerPlayerId = -1;

        int targetUnitId = -1;
        int ownerUnitId = -1;

        float offsetX;
        float offsetY;
    }
}