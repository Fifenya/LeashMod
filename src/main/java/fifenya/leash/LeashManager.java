package fifenya.leash;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.util.CommandHandler;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.game.EventType.TapEvent;
import mindustry.game.EventType.Trigger;
import mindustry.game.EventType.WorldLoadEvent;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;

import java.util.concurrent.ConcurrentHashMap;

public final class LeashManager {
    public static final float MAX_LENGTH = 120f;
    public static final float TAP_RADIUS = 24f;

    private static final ConcurrentHashMap<String, LeashData> leashes = new ConcurrentHashMap<>();
    private static boolean initialized = false;

    private LeashManager() {
    }

    public static void init() {
        if (initialized) return;
        initialized = true;

        Events.run(Trigger.update, LeashManager::update);
        Events.run(Trigger.draw, LeashManager::draw);
        Events.on(TapEvent.class, LeashManager::onTap);
        Events.on(WorldLoadEvent.class, e -> registerPacketHandlers());
        Events.on(ClientLoadEvent.class, e -> Core.app.post(LeashUI::addLeashButton));
    }

    public static void registerClientCommands(CommandHandler handler) {
        handler.<Player>register("leash", "<target|nearest> [radius]", "Прицепить поводок", (args, player) -> {
            if (player == null) return;

            Unit owner = player.unit();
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
                target = findNearestUnit(owner, radius);
            } else {
                target = findTarget(query);
            }

            if (target == null || target == owner || target.dead()) {
                player.sendMessage("[scarlet]Цель не найдена.");
                return;
            }

            attach(target, owner);
            player.sendMessage("[green]Поводок прицеплен к " + describe(target));
        });

        handler.<Player>register("unleash", "<target|all>", "Отцепить поводок", (args, player) -> {
            if (player == null) return;

            if (args[0].equalsIgnoreCase("all")) {
                detachAll();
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
        });
    }

    private static void registerPacketHandlers() {
        if (Vars.netServer == null) return;

        Vars.netServer.addPacketHandler("leash-attach", (player, data) -> {
            try {
                int unitId = Integer.parseInt(data);
                Unit target = Groups.unit.find(u -> u.id() == unitId);
                Unit owner = player.unit();

                if (target != null && owner != null && target != owner && !target.dead() && !owner.dead()) {
                    attach(target, owner);
                    Log.info("[Leash] @ прицепил поводок к @", player.name(), describe(target));
                }
            } catch (Exception e) {
                Log.err("[Leash] Ошибка обработки leash-attach: " + e.getMessage());
            }
        });

        Vars.netServer.addPacketHandler("leash-detach", (player, data) -> {
            try {
                int unitId = Integer.parseInt(data);
                Unit target = Groups.unit.find(u -> u.id() == unitId);

                if (target != null) {
                    String key = keyFor(target);
                    if (leashes.remove(key) != null) {
                        Log.info("[Leash] @ отцепил поводок от @", player.name(), describe(target));
                    }
                }
            } catch (Exception e) {
                Log.err("[Leash] Ошибка обработки leash-detach: " + e.getMessage());
            }
        });
    }

    private static void onTap(TapEvent event) {
        if (Vars.headless) return;

        Unit foundUnit = null;
        Player foundPlayer = null;
        float bestDist = TAP_RADIUS;

        float worldX = event.tile.worldx();
        float worldY = event.tile.worldy();

        for (Unit u : Groups.unit) {
            if (u.dead() || !u.isAdded()) continue;
            float d = Mathf.dst(u.x, u.y, worldX, worldY);
            if (d < bestDist) {
                bestDist = d;
                foundUnit = u;
            }
        }

        for (Player p : Groups.player) {
            Unit u = p.unit();
            if (u == null || u.dead() || !u.isAdded()) continue;
            float d = Mathf.dst(u.x, u.y, worldX, worldY);
            if (d < bestDist) {
                bestDist = d;
                foundPlayer = p;
                foundUnit = u;
            }
        }

        if (foundUnit != null) {
            Vec2 screen = Core.camera.project(worldX, worldY);
            LeashUI.showMenu(foundUnit, foundPlayer, screen.x, screen.y);
        } else {
            LeashUI.hideMenu();
        }
    }

    public static void requestAttach(Unit target) {
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-attach", String.valueOf(target.id()));
        } else {
            Unit owner = Vars.player != null ? Vars.player.unit() : null;
            if (owner != null && owner != target) {
                attach(target, owner);
            }
        }
    }

    public static void requestDetach(Unit target) {
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-detach", String.valueOf(target.id()));
        } else {
            String key = keyFor(target);
            leashes.remove(key);
        }
    }

    public static void detachAll() {
        leashes.clear();
    }

    public static boolean isLeashed(Unit unit) {
        if (unit == null) return false;
        String key = keyFor(unit);
        return leashes.containsKey(key);
    }

    public static void updateAllRopeSkins(String skin) {
        for (LeashData data : leashes.values()) {
            if (data.rope != null) {
                data.rope.setSkin(skin);
            }
        }
    }

    private static void update() {
        if (Vars.state == null || !Vars.state.isGame()) return;
        if (Vars.net != null && Vars.net.client()) return;

        leashes.values().removeIf(data -> {
            Unit target = resolveUnit(data.targetPlayerId, data.targetUnitId);
            Unit owner = resolveUnit(data.ownerPlayerId, data.ownerUnitId);

            if (target == null || owner == null || target.dead() || owner.dead() || !target.isAdded() || !owner.isAdded()) {
                return true;
            }

            if (data.rope == null) {
                data.rope = new LeashRope();
                data.rope.setSkin(LeashConfig.getRopeSkin());
                data.rope.init(owner, target);
            }

            data.rope.update(owner, target);

            float ropeLength = data.rope.getTotalLength();
            if (ropeLength > MAX_LENGTH) {
                float pullStrength = (ropeLength - MAX_LENGTH) * 0.1f;
                Vec2 dir = new Vec2(owner.x - target.x, owner.y - target.y).nor();
                target.vel.add(dir.scl(pullStrength));
            }

            return false;
        });
    }

    private static void draw() {
        if (Vars.headless || Vars.state == null || !Vars.state.isGame()) return;

        for (LeashData data : leashes.values()) {
            if (data.rope == null) continue;

            Vec2[] points = data.rope.getPoints();
            String skin = data.rope.getSkin();
            float stroke = data.rope.getStrokeWidth();
            float nodeSize = data.rope.getNodeSize();

            switch (skin) {
                case "chain":
                    Draw.color(Color.lightGray);
                    Lines.stroke(stroke);
                    for (int i = 0; i < points.length - 1; i++) {
                        Lines.line(points[i].x, points[i].y, points[i + 1].x, points[i + 1].y);
                    }
                    Draw.color(Color.gray);
                    for (Vec2 p : points) {
                        Fill.circle(p.x, p.y, nodeSize);
                    }
                    break;

                case "energy":
                    Draw.color(Color.cyan);
                    Lines.stroke(stroke);
                    for (int i = 0; i < points.length - 1; i++) {
                        Lines.line(points[i].x, points[i].y, points[i + 1].x, points[i + 1].y);
                    }
                    Draw.color(Color.white);
                    for (Vec2 p : points) {
                        Fill.circle(p.x, p.y, nodeSize * 0.7f);
                    }
                    break;

                case "leather":
                    Draw.color(Color.brown);
                    Lines.stroke(stroke);
                    for (int i = 0; i < points.length - 1; i++) {
                        Lines.line(points[i].x, points[i].y, points[i + 1].x, points[i + 1].y);
                    }
                    Draw.color(Color.darkGray);
                    for (Vec2 p : points) {
                        Fill.circle(p.x, p.y, nodeSize);
                    }
                    break;

                default:
                    Draw.color(Color.brown);
                    Lines.stroke(stroke);
                    for (int i = 0; i < points.length - 1; i++) {
                        Lines.line(points[i].x, points[i].y, points[i + 1].x, points[i + 1].y);
                    }
                    Draw.color(Color.orange);
                    for (Vec2 p : points) {
                        Fill.circle(p.x, p.y, nodeSize);
                    }
                    break;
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

        data.rope = new LeashRope();
        data.rope.setSkin(LeashConfig.getRopeSkin());
        data.rope.init(owner, target);

        leashes.put(data.key, data);
    }

    public static Unit findNearestUnit(Unit owner, float radius) {
        final Unit[] best = new Unit[1];
        final float[] bestDist = {Float.MAX_VALUE};

        Groups.unit.each(u -> {
            if (u == owner || u.dead()) return;
            float d = Mathf.dst(u.x, u.y, owner.x, owner.y);
            if (d <= radius && d < bestDist[0]) {
                bestDist[0] = d;
                best[0] = u;
            }
        });

        return best[0];
    }

    private static Unit findTarget(String query) {
        if (query == null || query.isEmpty()) return null;

        Player byName = Groups.player.find(p -> query.equalsIgnoreCase(p.name()));
        if (byName != null) {
            Unit u = byName.unit();
            if (u != null && !u.dead()) return u;
        }

        try {
            int id = Integer.parseInt(query);

            Player byPlayerId = Groups.player.find(p -> p.id() == id);
            if (byPlayerId != null) {
                Unit u = byPlayerId.unit();
                if (u != null && !u.dead()) return u;
            }

            Unit byUnitId = Groups.unit.find(u -> u.id() == id);
            if (byUnitId != null && !byUnitId.dead()) return byUnitId;
        } catch (NumberFormatException ignored) {
        }

        return null;
    }

    private static Unit resolveUnit(int playerId, int unitId) {
        if (playerId != -1) {
            Player p = Groups.player.find(pl -> pl.id() == playerId);
            if (p != null) {
                Unit u = p.unit();
                if (u != null && !u.dead()) return u;
            }
        }

        if (unitId != -1) {
            Unit u = Groups.unit.find(un -> un.id() == unitId);
            if (u != null && !u.dead()) return u;
        }

        return null;
    }

    private static Player playerByUnit(Unit unit) {
        if (unit == null) return null;
        return Groups.player.find(p -> p.unit() == unit);
    }

    private static String keyFor(Unit unit) {
        Player p = playerByUnit(unit);
        if (p != null) return "p:" + p.id();
        return "u:" + unit.id();
    }

    public static String describe(Unit unit) {
        Player p = playerByUnit(unit);
        if (p != null) return "игроку " + p.name();
        return "юниту #" + unit.id();
    }

    private static final class LeashData {
        String key;
        int targetPlayerId = -1;
        int ownerPlayerId = -1;
        int targetUnitId = -1;
        int ownerUnitId = -1;
        LeashRope rope = null;
    }
}