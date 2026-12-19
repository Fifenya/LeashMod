package fifenya.leash;

import arc.math.Mathf;
import arc.math.geom.Vec2;
import mindustry.gen.Unit;

public class LeashRope {
    public static final int SEGMENTS = 12;
    public static final String[] SKINS = {"default", "chain", "rope", "energy", "leather"};

    private final Vec2[] points = new Vec2[SEGMENTS];
    private final Vec2[] oldPoints = new Vec2[SEGMENTS];
    private final boolean[] pinned = new boolean[SEGMENTS];
    private float segLen = 8f;
    private String skin = "default";

    private float gravity = 0.4f;
    private float damping = 0.92f;
    private int iterations = 4;

    public LeashRope() {
        for (int i = 0; i < SEGMENTS; i++) {
            points[i] = new Vec2();
            oldPoints[i] = new Vec2();
        }
    }

    public void setSkin(String skin) {
        this.skin = skin;
        switch (skin) {
            case "chain":
                gravity = 0.6f;
                damping = 0.90f;
                iterations = 6;
                break;
            case "energy":
                gravity = 0.05f;
                damping = 0.96f;
                iterations = 8;
                break;
            case "leather":
                gravity = 0.5f;
                damping = 0.88f;
                iterations = 4;
                break;
            default:
                gravity = 0.4f;
                damping = 0.92f;
                iterations = 4;
                break;
        }
    }

    public String getSkin() {
        return skin;
    }

    public void setLength(float length) {
        segLen = Math.max(2f, length / (SEGMENTS - 1));
    }

    public void init(Unit owner, Unit target, float length) {
        setLength(length);
        for (int i = 0; i < SEGMENTS; i++) {
            float t = (float) i / (SEGMENTS - 1);
            points[i].set(owner.x + (target.x - owner.x) * t, owner.y + (target.y - owner.y) * t);
            oldPoints[i].set(points[i]);
            pinned[i] = i == 0 || i == SEGMENTS - 1;
        }
    }

    public void update(Unit owner, Unit target) {
        if (owner == null || target == null || owner.dead() || target.dead()) return;

        points[0].set(owner.x, owner.y);
        points[SEGMENTS - 1].set(target.x, target.y);

        for (int i = 0; i < SEGMENTS; i++) {
            if (pinned[i]) continue;

            Vec2 velocity = new Vec2(points[i]).sub(oldPoints[i]).scl(damping);
            velocity.y -= gravity;

            oldPoints[i].set(points[i]);
            points[i].add(velocity);
        }

        for (int iter = 0; iter < iterations; iter++) {
            for (int i = 0; i < SEGMENTS - 1; i++) {
                Vec2 p1 = points[i];
                Vec2 p2 = points[i + 1];

                Vec2 delta = new Vec2(p2).sub(p1);
                float dist = delta.len();
                if (dist == 0) continue;

                float diff = (segLen - dist) / dist;

                if (!pinned[i] && !pinned[i + 1]) {
                    Vec2 offset = delta.scl(0.5f * diff);
                    p1.sub(offset);
                    p2.add(offset);
                } else if (!pinned[i]) {
                    p1.sub(delta.scl(diff));
                } else if (!pinned[i + 1]) {
                    p2.add(delta.scl(diff));
                }
            }
        }
    }

    public Vec2[] getPoints() {
        return points;
    }

    public float getTotalLength() {
        float len = 0;
        for (int i = 0; i < SEGMENTS - 1; i++) {
            len += points[i].dst(points[i + 1]);
        }
        return len;
    }

    public float getStrokeWidth() {
        switch (skin) {
            case "chain": return 3f;
            case "energy": return 2f;
            case "leather": return 5f;
            default: return 2.5f;
        }
    }

    public float getNodeSize() {
        switch (skin) {
            case "chain": return 3f;
            case "energy": return 2.5f;
            case "leather": return 1.2f;
            default: return 2f;
        }
    }
}