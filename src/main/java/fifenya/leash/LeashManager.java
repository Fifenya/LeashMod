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
import arc.util.Time;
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
    public static final float LOCK_LENGTH = 28f;
    public static final float TAP_RADIUS = 24f;

    private static final float SELF_PULL_FACTOR = 0.12f;
    private static final float SELF_PULL_CAP = 5f;
    private static final float CLAMP_FACTOR = 2.5f;
    private static final int CLAMP_INTERVAL = 30;
    private static final int LOCK_SYNC_INTERVAL = 6;
    private static final int SYNC_INTERVAL = 120;

    private static final ConcurrentHashMap<String, LeashData> leashes = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Integer> playerSkins = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Boolean> playerLockShorten = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, ClientLeash> clientLeashes = new ConcurrentHashMap<>();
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
        Events.on(WorldLoadEvent.class, e -> {
            registerPacketHandlers();
            if (!Vars.headless && Vars.player != null && Vars.net.client()) {
                Call.serverPacketReliable("leash-skin", String.valueOf(skinIndex(LeashConfig.getRopeSkin())));
                Call.serverPacketReliable("leash-locklen", LeashConfig.getLockShorten() ? "1" : "0");
            }
        });
        Events.on(ClientLoadEvent.class, e -> Core.app.post(LeashUI::addLeashButton));
    }

    public static int skinIndex(String name) {
        for (int i = 0; i < LeashRope.SKINS.length; i++) {
            if (LeashRope.SKINS[i].equalsIgnoreCase(name)) return i;
        }
        return 0;
    }

    private static float pullScale(String skin) {
        switch (skin) {
            case "energy": return 1.3f;
            case "chain": return 1.1f;
            case "leather": return 0.8f;
            default: return 1f;
        }
    }

    public static float effectiveLength(boolean locked, boolean shorten) {
        return locked && shorten ? LOCK_LENGTH : MAX_LENGTH;
    }

    public static void handleSync(int[] targets, int[] owners, int[] skins, boolean[] locked,
                                  boolean[] shorten, float[] lockX, float[] lockY) {
        clientLeashes.clear();
        for (int i = 0; i < targets.length; i++) {
            ClientLeash c = new ClientLeash();
            c.ownerId = owners[i];
            c.skin = skins[i];
            c.locked = locked[i];
            c.shorten = shorten[i];
            c.lockOffX = lockX[i];
            c.lockOffY = lockY[i];
            clientLeashes.put(targets[i], c);
        }
        clientRopes.keySet().removeIf(id -> !clientLeashes.containsKey(id));

        for (Map.Entry<Integer, LeashRope> e : clientRopes.entrySet()) {
            ClientLeash c = clientLeashes.get(e.getKey());
            if (c != null) {
                e.getValue().setSkin(LeashRope.SKINS[Math.max(0, Math.min(c.skin, LeashRope.SKINS.length - 1))]);
                e.getValue().setLength(effectiveLength(c.locked, c.shorten));
            }
        }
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
                Log.err("[Leash] leash-attach: " + e.getMessage());
            }
        });

        Vars.netServer.addPacketHandler("leash-detach", (player, data) -> {
            try {
                int unitId = Integer.parseInt(data);
                Unit target = Groups.unit.find(u -> u.id() == unitId);
                if (target != null && leashes.remove(keyFor(target)) != null) {
                    broadcastSync();
                }
            } catch (Exception e) {
                Log.err("[Leash] leash-detach: " + e.getMessage());
            }
        });

        Vars.netServer.addPacketHandler("leash-detach-all", (player, data) -> {
            leashes.clear();
            broadcastSync();
        });

        Vars.netServer.addPacketHandler("leash-detach-mine", (player, data) -> {
            serverDetachMine(player.id());
        });

        Vars.netServer.addPacketHandler("leash-skin", (player, data) -> {
            try {
                applySkin(player.id(), Integer.parseInt(data));
            } catch (Exception e) {
                Log.err("[Leash] leash-skin: " + e.getMessage());
            }
        });

        Vars.netServer.addPacketHandler("leash-locklen", (player, data) -> {
            applyLockShorten(player.id(), "1".equals(data));
        });

        Vars.netServer.addPacketHandler("leash-lock", (player, data) -> {
            try {
                String[] parts = data.split(":");
                int unitId = Integer.parseInt(parts[0]);
                boolean lock = Integer.parseInt(parts[1]) == 1;
                Unit target = Groups.unit.find(u -> u.id() == unitId);
                if (target != null) applyLock(target, lock, player);
            } catch (Exception e) {
                Log.err("[Leash] leash-lock: " + e.getMessage());
            }
        });
    }

    private static void serverDetachMine(int playerId) {
        leashes.values().removeIf(d -> d.ownerPlayerId == playerId);
        broadcastSync();
    }

    private static void applySkin(int playerId, int idx) {
        if (idx < 0 || idx >= LeashRope.SKINS.length) return;
        playerSkins.put(playerId, idx);
        for (LeashData d : leashes.values()) {
            if (d.ownerPlayerId == playerId) {
                d.skin = idx;
                if (d.rope != null) d.rope.setSkin(LeashRope.SKINS[idx]);
            }
        }
        broadcastSync();
    }

    private static void applyLockShorten(int playerId, boolean value) {
        playerLockShorten.put(playerId, value);
        for (LeashData d : leashes.values()) {
            if (d.ownerPlayerId == playerId && d.rope != null) {
                d.rope.setLength(effectiveLength(d.locked, value));
            }
        }
        broadcastSync();
    }

    private static void applyLock(Unit target, boolean lock, Player requester) {
        LeashData d = leashes.get(keyFor(target));
        if (d == null) return;
        if (requester != null && d.ownerPlayerId != requester.id()) return;

        d.locked = lock;

        if (lock) {
            Unit owner = resolveUnit(d.ownerPlayerId, d.ownerUnitId);
            if (owner != null) {
                d.lockOffX = target.x - owner.x;
                d.lockOffY = target.y - owner.y;
            }
        }

        if (d.rope != null) {
            d.rope.setLength(effectiveLength(lock, playerLockShorten.getOrDefault(d.ownerPlayerId, true)));
        }
        broadcastSync();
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
            if (owner != null && owner != target) attach(target, owner);
        }
    }

    public static void requestDetach(Unit target) {
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-detach", String.valueOf(target.id()));
        } else {
            if (leashes.remove(keyFor(target)) != null) broadcastSync();
        }
    }

    public static void detachAll() {
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-detach-all", "");
            clientLeashes.clear();
            clientRopes.clear();
        } else {
            leashes.clear();
            broadcastSync();
        }
    }

    public static void detachMine() {
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-detach-mine", "");
            Unit my = Vars.player != null ? Vars.player.unit() : null;
            if (my != null) {
                int myId = my.id();
                clientLeashes.values().removeIf(c -> c.ownerId == myId);
                clientRopes.keySet().removeIf(id -> !clientLeashes.containsKey(id));
            }
        } else {
            if (Vars.player != null) serverDetachMine(Vars.player.id());
        }
    }

    public static void setMySkin(int idx) {
        if (idx < 0 || idx >= LeashRope.SKINS.length) return;
        LeashConfig.saveRopeSkin(LeashRope.SKINS[idx]);
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-skin", String.valueOf(idx));
        } else {
            applySkin(Vars.player != null ? Vars.player.id() : -1, idx);
        }
    }

    public static void setLockShorten(boolean value) {
        LeashConfig.saveLockShorten(value);
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-locklen", value ? "1" : "0");
        } else {
            applyLockShorten(Vars.player != null ? Vars.player.id() : -1, value);
        }
    }

    public static void requestToggleLock(Unit target) {
        boolean want = !isLocked(target);
        if (Vars.net != null && Vars.net.client()) {
            Call.serverPacketReliable("leash-lock", target.id() + ":" + (want ? 1 : 0));
        } else {
            applyLock(target, want, Vars.player);
        }
    }

    public static boolean isLeashed(Unit unit) {
        if (unit == null) return false;
        return clientLeashes.containsKey(unit.id()) || leashes.containsKey(keyFor(unit));
    }

    public static boolean isLocked(Unit unit) {
        if (unit == null) return false;
        ClientLeash c = clientLeashes.get(unit.id());
        if (c != null) return c.locked;
        LeashData d = leashes.get(keyFor(unit));
        return d != null && d.locked;
    }

    public static boolean amOwner(Unit unit) {
        if (unit == null || Vars.player == null) return false;
        ClientLeash c = clientLeashes.get(unit.id());
        if (c != null) {
            Unit my = Vars.player.unit();
            return my != null && c.ownerId == my.id();
        }
        LeashData d = leashes.get(keyFor(unit));
        return d != null && d.ownerPlayerId == Vars.player.id();
    }

    public static String ownerNameOf(Unit unit) {
        Unit owner = localOwnerForTarget(unit);
        if (owner == null) return "?";
        Player p = playerByUnit(owner);
        return p != null ? p.name() : "Юнит #" + owner.id();
    }

    public static String skinNameOf(Unit unit) {
        int idx = 0;
        ClientLeash c = clientLeashes.get(unit.id());
        if (c != null) {
            idx = c.skin;
        } else {
            LeashData d = leashes.get(keyFor(unit));
            if (d != null) idx = d.skin;
        }
        if (idx < 0 || idx >= LeashRope.SKINS.length) idx = 0;
        return LeashRope.SKINS[idx];
    }

    private static void update() {
        if (Vars.state == null || !Vars.state.isGame()) return;

        if (!Vars.net.client()) {
            syncTimer++;

            leashes.values().removeIf(data -> {
                Unit target = resolveUnit(data.targetPlayerId, data.targetUnitId);
                Unit owner = resolveUnit(data.ownerPlayerId, data.ownerUnitId);

                if (target == null || owner == null || target.dead() || owner.dead() || !target.isAdded() || !owner.isAdded()) {
                    return true;
                }

                boolean shorten = playerLockShorten.getOrDefault(data.ownerPlayerId, true);
                float maxLen = effectiveLength(data.locked, shorten);

                if (data.rope == null) {
                    data.rope = new LeashRope();
                    data.rope.setSkin(LeashRope.SKINS[data.skin]);
                    data.rope.init(owner, target, maxLen);
                }
                data.rope.setSkin(LeashRope.SKINS[data.skin]);
                data.rope.setLength(maxLen);
                data.rope.update(owner, target);

                if (data.locked) {
                    // Ограничение: собственное движение отключено, жёсткая переноска
                    target.set(owner.x + data.lockOffX, owner.y + data.lockOffY);
                    target.vel.setZero();

                    Player tp = playerByUnit(target);
                    if (tp != null && tp.con != null && Vars.net.server() && syncTimer % LOCK_SYNC_INTERVAL == 0) {
                        Call.setPosition(tp.con, target.x, target.y);
                    }
                } else {
                    float dist = Mathf.dst(owner.x, owner.y, target.x, target.y);
                    Player tp = playerByUnit(target);
                    float scale = pullScale(LeashRope.SKINS[data.skin]);

                    if (tp == null) {
                        if (dist > maxLen) {
                            Vec2 dir = new Vec2(owner.x - target.x, owner.y - target.y);
                            if (dir.len() > 0.001f) {
                                dir.nor();
                                float pull = Math.min((dist - maxLen) * 0.2f * scale, 8f * scale);
                                target.vel.add(dir.x * pull, dir.y * pull);
                            }
                        }
                    } else if (dist > maxLen * CLAMP_FACTOR
                            && tp.con != null
                            && Vars.net.server()
                            && syncTimer % CLAMP_INTERVAL == 0) {
                        Vec2 dir = new Vec2(owner.x - target.x, owner.y - target.y);
                        if (dir.len() > 0.001f) {
                            dir.nor();
                            float nx = owner.x - dir.x * maxLen;
                            float ny = owner.y - dir.y * maxLen;
                            target.set(nx, ny);
                            Call.setPosition(tp.con, nx, ny);
                        }
                    }
                }

                return false;
            });

            if (syncTimer % SYNC_INTERVAL == 0) broadcastSync();
        } else {
            Iterator<Map.Entry<Integer, ClientLeash>> it = clientLeashes.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, ClientLeash> e = it.next();
                ClientLeash c = e.getValue();
                Unit target = Groups.unit.find(u -> u.id() == e.getKey());
                Unit owner = Groups.unit.find(u -> u.id() == c.ownerId);

                if (target == null || owner == null || target.dead() || owner.dead()) {
                    it.remove();
                    clientRopes.remove(e.getKey());
                    continue;
                }

                LeashRope rope = clientRopes.get(e.getKey());
                if (rope == null) {
                    rope = new LeashRope();
                    rope.init(owner, target, effectiveLength(c.locked, c.shorten));
                    clientRopes.put(e.getKey(), rope);
                }
                rope.setSkin(LeashRope.SKINS[Math.max(0, Math.min(c.skin, LeashRope.SKINS.length - 1))]);
                rope.setLength(effectiveLength(c.locked, c.shorten));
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

        boolean locked = isLocked(u);

        if (locked) {
            // Отключаем собственное движение: перетираем ввод позицией переноски
            float ox, oy;
            if (Vars.net.client()) {
                ClientLeash c = clientLeashes.get(u.id());
                ox = c != null ? c.lockOffX : 0f;
                oy = c != null ? c.lockOffY : 0f;
            } else {
                LeashData d = leashes.get(keyFor(u));
                ox = d != null ? d.lockOffX : 0f;
                oy = d != null ? d.lockOffY : 0f;
            }
            u.set(owner.x + ox, owner.y + oy);
            u.vel.setZero();
        } else {
            boolean shorten = localShortenForTarget(u);
            float maxLen = effectiveLength(false, shorten);
            float scale = pullScale(myRope.getSkin());
            float factor = SELF_PULL_FACTOR * scale;
            float cap = SELF_PULL_CAP * scale;

            float dist = Mathf.dst(owner.x, owner.y, u.x, u.y);
            if (dist > maxLen) {
                Vec2 dir = new Vec2(owner.x - u.x, owner.y - u.y);
                if (dir.len() > 0.001f) {
                    dir.nor();
                    float pull = Math.min((dist - maxLen) * factor, cap);
                    u.move(dir.x * pull, dir.y * pull);
                }
            }
        }

        Core.camera.position.set(u.x, u.y);
    }

    private static boolean localShortenForTarget(Unit u) {
        if (Vars.net.client()) {
            ClientLeash c = clientLeashes.get(u.id());
            return c == null || c.shorten;
        }
        LeashData d = leashes.get(keyFor(u));
        return d == null || playerLockShorten.getOrDefault(d.ownerPlayerId, true);
    }

    private static LeashRope localRopeForTarget(Unit u) {
        if (Vars.net.client()) return clientRopes.get(u.id());
        LeashData d = leashes.get(keyFor(u));
        return d != null ? d.rope : null;
    }

    private static Unit localOwnerForTarget(Unit u) {
        if (Vars.net.client()) {
            ClientLeash c = clientLeashes.get(u.id());
            if (c == null) return null;
            return Groups.unit.find(x -> x.id() == c.ownerId);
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
        p.skins = new int[n];
        p.locked = new boolean[n];
        p.shorten = new boolean[n];
        p.lockX = new float[n];
        p.lockY = new float[n];

        int i = 0;
        for (LeashData d : leashes.values()) {
            Unit t = resolveUnit(d.targetPlayerId, d.targetUnitId);
            Unit o = resolveUnit(d.ownerPlayerId, d.ownerUnitId);
            if (t == null || o == null) continue;
            p.targetIds[i] = t.id();
            p.ownerIds[i] = o.id();
            p.skins[i] = d.skin;
            p.locked[i] = d.locked;
            p.shorten[i] = playerLockShorten.getOrDefault(d.ownerPlayerId, true);
            p.lockX[i] = d.lockOffX;
            p.lockY[i] = d.lockOffY;
            i++;
        }

        if (i != n) {
            p.targetIds = Arrays.copyOf(p.targetIds, i);
            p.ownerIds = Arrays.copyOf(p.ownerIds, i);
            p.skins = Arrays.copyOf(p.skins, i);
            p.locked = Arrays.copyOf(p.locked, i);
            p.shorten = Arrays.copyOf(p.shorten, i);
            p.lockX = Arrays.copyOf(p.lockX, i);
            p.lockY = Arrays.copyOf(p.lockY, i);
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
        Draw.reset();

        Vec2[] pts = rope.getPoints();
        String skin = rope.getSkin();

        switch (skin) {
            case "energy": {
                Draw.color(Color.cyan, 0.3f);
                Lines.stroke(6f);
                for (int i = 0; i < pts.length - 1; i++) {
                    Lines.line(pts[i].x, pts[i].y, pts[i + 1].x, pts[i + 1].y);
                }
                Draw.color(Color.white);
                Lines.stroke(1.5f);
                for (int i = 0; i < pts.length - 1; i++) {
                    Vec2 a = pts[i], b = pts[i + 1];
                    float px = -(b.y - a.y), py = b.x - a.x;
                    float pl = Mathf.len(px, py);
                    if (pl > 0.001f) {
                        px /= pl;
                        py /= pl;
                    }
                    float off = Mathf.sin(i * 2.5f + Time.time * 0.3f) * 2.5f;
                    float mx = (a.x + b.x) / 2f + px * off;
                    float my = (a.y + b.y) / 2f + py * off;
                    Lines.line(a.x, a.y, mx, my);
                    Lines.line(mx, my, b.x, b.y);
                }
                for (int i = 1; i < pts.length - 1; i++) {
                    float r = 2f + Mathf.sin(Time.time * 0.2f + i) * 1f;
                    Draw.color(Color.cyan);
                    Fill.circle(pts[i].x, pts[i].y, r + 1.5f);
                    Draw.color(Color.white);
                    Fill.circle(pts[i].x, pts[i].y, r * 0.6f);
                }
                break;
            }
            case "chain": {
                Draw.color(Color.lightGray);
                Lines.stroke(3f);
                for (int i = 0; i < pts.length - 1; i++) {
                    Lines.line(pts[i].x, pts[i].y, pts[i + 1].x, pts[i + 1].y);
                    float mx = (pts[i].x + pts[i + 1].x) / 2f;
                    float my = (pts[i].y + pts[i + 1].y) / 2f;
                    Draw.color(Color.gray);
                    Lines.stroke(1.5f);
                    Lines.circle(mx, my, 3f);
                    Draw.color(Color.lightGray);
                    Lines.stroke(3f);
                }
                break;
            }
            case "leather": {
                Draw.color(Color.valueOf("5a3a22"));
                Lines.stroke(5f);
                for (int i = 0; i < pts.length - 1; i++) {
                    Lines.line(pts[i].x, pts[i].y, pts[i + 1].x, pts[i + 1].y);
                }
                Draw.color(Color.valueOf("d8c8a8"));
                for (int i = 1; i < pts.length - 1; i += 2) {
                    Fill.circle(pts[i].x, pts[i].y, 1.2f);
                }
                break;
            }
            default: {
                for (int strand = 0; strand < 2; strand++) {
                    Draw.color(strand == 0 ? Color.valueOf("c8a06a") : Color.valueOf("8b5a2b"));
                    Lines.stroke(2f);
                    for (int i = 0; i < pts.length - 1; i++) {
                        Vec2 a = pts[i], b = pts[i + 1];
                        float px = -(b.y - a.y), py = b.x - a.x;
                        float pl = Mathf.len(px, py);
                        if (pl > 0.001f) {
                            px /= pl;
                            py /= pl;
                        }
                        float o1 = Mathf.sin(i * 1.7f + strand * Mathf.PI) * 1.4f;
                        float o2 = Mathf.sin((i + 1) * 1.7f + strand * Mathf.PI) * 1.4f;
                        Lines.line(a.x + px * o1, a.y + py * o1, b.x + px * o2, b.y + py * o2);
                    }
                }
                break;
            }
        }

        Draw.color(Color.lightGray);
        Lines.stroke(2f);
        Lines.circle(pts[0].x, pts[0].y, 6f);
        Lines.circle(pts[pts.length - 1].x, pts[pts.length - 1].y, 6f);

        Draw.reset();
    }

    public static void attach(Unit target, Unit owner) {
        if (target == null || owner == null || target == owner || target.dead() || owner.dead()) return;

        LeashData data = new LeashData();
        data.key = keyFor(target);

        Player targetPlayer = playerByUnit(target);
        Player ownerPlayer = playerByUnit(owner);

        data.targetPlayerId = targetPlayer != null ? targetPlayer.id() : -1;
        data.ownerPlayerId = ownerPlayer != null ? ownerPlayer.id() : -1;
        data.targetUnitId = target.id();
        data.ownerUnitId = owner.id();
        data.skin = playerSkins.getOrDefault(data.ownerPlayerId, 0);

        data.rope = new LeashRope();
        data.rope.setSkin(LeashRope.SKINS[data.skin]);
        data.rope.init(owner, target, MAX_LENGTH);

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

    private static final class ClientLeash {
        int ownerId;
        int skin;
        boolean locked;
        boolean shorten;
        float lockOffX;
        float lockOffY;
    }

    private static final class LeashData {
        String key;
        int targetPlayerId = -1;
        int ownerPlayerId = -1;
        int targetUnitId = -1;
        int ownerUnitId = -1;
        int skin = 0;
        boolean locked = false;
        float lockOffX = 0f;
        float lockOffY = 0f;
        LeashRope rope = null;
    }
}