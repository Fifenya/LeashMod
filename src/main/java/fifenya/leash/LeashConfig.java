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

import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class LeashManager {
    public static final float MAX_LENGTH = 120f;
    public static final float TAP_RADIUS = 24f;

    private static final float SELF_PULL_FACTOR = 0.12f;
    private static final float SELF_PULL_CAP = 5f;
    private static final float CLAMP_FACTOR = 2.5f;
    private static final int CLAMP_INTERVAL = 30;
    private static final int SYNC_INTERVAL = 120;

    private static final ConcurrentHashMap<String, LeashData> leashes = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Integer> clientLeashes = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, LeashRope> clientRopes = new ConcurrentHashMap<>();

    private static int syncTimer = 0;
    private static boolean initialized = false;

    private LeashManager() {
    }

    public static void init() {
        if (initialized) return;
        initialized = true;

        try {
            Vars.net.registerPacket(LeashSyncPacket::new);
        } catch (Throwable t) {
            Log.err("[Leash] Не удалось зарегистрировать пакет: " + t.getMessage());
        }

        Events.run(Trigger.update, LeashManager::update);
        Events.run(Trigger.draw, LeashManager::draw);
        Events.on(TapEvent.class, LeashManager::onTap);
        Events.on(WorldLoadEvent.class, e -> registerPacketHandlers());
        Events.on(ClientLoadEvent.class, e -> Core.app.post(LeashUI::addLeashButton));
    }

    public static void handleSync(int[] targets, int[] owners) {
        clientLeashes.clear();
        for (int i = 0; i < targets.length && i < owners.length; i++) {
            clientLeashes.put(targets[i], owners[i]);
        }
        clientRopes.keySet().removeIf(id -> !clientLeashes.containsKey(id));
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
                broadcastSync();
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
                        broadcastSync();
                    }
                }
            } catch (Exception e) {
                Log.err("[Leash] Ошибка обработки leash-detach: " + e.getMessage());
            }
        });

        Vars.netServer.addPacketHandler("leash-detach-all", (player, data) -> {
            leashes.clear();
            broadcastSync();
        });
    }

    private static void onTap(TapEvent event) {
        if (Vars.headless) return;
        if (event.player != Vars.player) return;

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
            if (leashes.remove(key) != null) {
                broadcastSync();
            }
        }
    }

    public static void detachAll() {
        if (Vars.net != null && Vars.net.client()) {
            // Клиент: шлём запрос на сервер и сразу чистим локальную картину
            Call.serverPacketReliable("leash-detach-all", "");
            clientLeashes.clear();
            clientRopes.clear();
        } else {
            leashes.clear();
            broadcastSync();
        }
    }

    public static boolean isLeashed(Unit unit) {
        if (unit == null) return false;
        if (clientLeashes.containsKey(unit.id())) return true;
        return leashes.containsKey(keyFor(unit));
    }

    public static void updateAllRopeSkins(String skin) {
        for (LeashData data : leashes.values()) {
            if (data.rope != null) data.rope.setSkin(skin);
        }
        for (LeashRope rope : clientRopes.values()) {
            rope.setSkin(skin);
        }
    }

    private static void update() {
        if (Vars.state == null || !Vars.state.isGame()) return;

        if (!Vars.net.client()) {
            // Сервер / хост / одиночная игра
            syncTimer++;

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
                Player tp = playerByUnit(target);

                if (tp == null) {
                    // Юнит под ИИ: сервер тянет скоростью
                    if (ropeLength > MAX_LENGTH) {
                        Vec2 dir = new Vec2(owner.x - target.x, owner.y - target.y);
                        if (dir.len() > 0.001f) {
                            dir.nor();
                            float pull = Math.min((ropeLength - MAX_LENGTH) * 0.2f, 8f);
                            target.vel.add(dir.x * pull, dir.y * pull);
                        }
                    }
                } else if (ropeLength > MAX_LENGTH * CLAMP_FACTOR
                        && tp.con != null
                        && Vars.net.server()
                        && syncTimer % CLAMP_INTERVAL == 0) {
                    // Редкий анти-чит кламп: только если верёвку игнорируют совсем
                    Vec2 dir = new Vec2(owner.x - target.x, owner.y - target.y);
                    if (dir.len() > 0.001f) {
                        dir.nor();
                        float nx = owner.x - dir.x * MAX_LENGTH;
                        float ny = owner.y - dir.y * MAX_LENGTH;
                        target.set(nx, ny);
                        Call.setPosition(tp.con, nx, ny);
                    }
                }
                // Игроки тянут себя сами на своих клиентах (блок selfPullAndCamera)

                return false;
            });

            if (syncTimer % SYNC_INTERVAL == 0) {
                broadcastSync();
            }
        } else {
            // Клиент: локальная симуляция визуальных верёвок
            Iterator<Map.Entry<Integer, Integer>> it = clientLeashes.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, Integer> e = it.next();
                Unit target = Groups.unit.find(u -> u.id() == e.getKey());
                Unit owner = Groups.unit.find(u -> u.id() == e.getValue());

                if (target == null || owner == null || target.dead() || owner.dead()) {
                    it.remove();
                    clientRopes.remove(e.getKey());
                    continue;
                }

                LeashRope rope = clientRopes.get(e.getKey());
                if (rope == null) {
                    rope = new LeashRope();
                    rope.setSkin(LeashConfig.getRopeSkin());
                    rope.init(owner, target);
                    clientRopes.put(e.getKey(), rope);
                }
                rope.update(owner, target);
            }
        }

        selfPullAndCamera();
    }

    private static void selfPullAndCamera() {
        if (Vars.headless || Vars.player == null) return;

        Unit u = Vars.player.unit();
        if (u == null || u.dead()) return;

        LeashRope myRope = localRopeForTarget(u);
        if (myRope == null) return;

        Unit owner = localOwnerForTarget(u);
        if (owner == null || owner.dead()) return;

        float len = myRope.getTotalLength();
        if (len > MAX_LENGTH) {
            Vec2 dir = new Vec2(owner.x - u.x, owner.y - u.y);
            if (dir.len() > 0.001f) {
                dir.nor();
                float pull = Math.min((len - MAX_LENGTH) * SELF_PULL_FACTOR, SELF_PULL_CAP);
                u.move(dir.x * pull, dir.y * pull);
            }
        }

        // Камера следует за юнитом, пока тот на поводке
        Core.camera.position.set(u.x, u.y);
    }

    private static LeashRope localRopeForTarget(Unit u) {
        if (Vars.net.client()) {
            return clientRopes.get(u.id());
        }
        LeashData d = leashes.get(keyFor(u));
        return d != null ? d.rope : null;
    }

    private static Unit localOwnerForTarget(Unit u) {
        if (Vars.net.client()) {
            Integer oid = clientLeashes.get(u.id());
            if (oid == null) return null;
            return Groups.unit.find(x -> x.id() == oid);
        }
        LeashData d = leashes.get(keyFor(u));
        return d != null ? resolveUnit(d.ownerPlayerId, d.ownerUnitId) : null;
    }

    private static void broadcastSync() {
        if (Vars.net == null || !Vars.net.server()) return;

        LeashSyncPacket p = new LeashSyncPacket();
        int n = leashes.size();
        p.targetIds = new int[n];
        p.ownerIds = new int[n];

        int i = 0;
        for (LeashData d : leashes.values()) {
            Unit t = resolveUnit(d.targetPlayerId, d.targetUnitId);
            Unit o = resolveUnit(d.ownerPlayerId, d.ownerUnitId);
            if (t == null || o == null) continue;
            p.targetIds[i] = t.id();
            p.ownerIds[i] = o.id();
            i++;
        }

        if (i != n) {
            p.targetIds = Arrays.copyOf(p.targetIds, i);
            p.ownerIds = Arrays.copyOf(p.ownerIds, i);
        }

        Vars.net.send(p, true);
    }

    private static void draw() {
        if (Vars.headless || Vars.state == null || !Vars.state.isGame()) return;

        if (!Vars.net.client()) {
            for (LeashData d : leashes.values()) {
                if (d.rope != null) drawRope(d.rope);
            }
        } else {
            for (LeashRope r : clientRopes.values()) {
                drawRope(r);
            }
        }

        Draw.reset();
    }

    private static void drawRope(LeashRope rope) {
        Vec2[] points = rope.getPoints();
        String skin = rope.getSkin();
        float stroke = rope.getStrokeWidth();
        float nodeSize = rope.getNodeSize();

        Color lineColor;
        Color nodeColor;

        switch (skin) {
            case "chain":
                lineColor = Color.lightGray;
                nodeColor = Color.gray;
                break;
            case "energy":
                lineColor = Color.cyan;
                nodeColor = Color.white;
                break;
            case "leather":
                lineColor = Color.brown;
                nodeColor = Color.darkGray;
                break;
            default:
                lineColor = Color.valueOf("8b5a2b");
                nodeColor = Color.orange;
                break;
        }

        Draw.color(lineColor);
        Lines.stroke(stroke);
        for (int i = 0; i < points.length - 1; i++) {
            Lines.line(points[i].x, points[i].y, points[i + 1].x, points[i + 1].y);
        }

        Draw.color(nodeColor);
        for (int i = 1; i < points.length - 1; i++) {
            Fill.circle(points[i].x, points[i].y, nodeSize);
        }

        Draw.color(Color.lightGray);
        Lines.stroke(2f);
        Lines.circle(points[0].x, points[0].y, 6f);
        Lines.circle(points[points.length - 1].x, points[points.length - 1].y, 6f);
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
        broadcastSync();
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