package fifenya.leash;

import arc.math.Mathf;
import arc.math.geom.Vec2;
import mindustry.gen.Unit;

public class LeashRope {
    public static final int SEGMENTS = 8;
    public static final float SEGMENT_LENGTH = 10f;
    public static final float GRAVITY = 0.3f;
    public static final float DAMPING = 0.95f;
    public static final int ITERATIONS = 3;

    private Vec2[] points;
    private Vec2[] oldPoints;
    private boolean[] pinned;

    public LeashRope() {
        points = new Vec2[SEGMENTS];
        oldPoints = new Vec2[SEGMENTS];
        pinned = new boolean[SEGMENTS];

        for (int i = 0; i < SEGMENTS; i++) {
            points[i] = new Vec2();
            oldPoints[i] = new Vec2();
            pinned[i] = false;
        }
    }

    public void init(Unit owner, Unit target) {
        Vec2 ownerPos = new Vec2(owner.x, owner.y);
        Vec2 targetPos = new Vec2(target.x, target.y);

        for (int i = 0; i < SEGMENTS; i++) {
            float t = (float) i / (SEGMENTS - 1);
            points[i].set(ownerPos).lerp(targetPos, t);
            oldPoints[i].set(points[i]);
        }

        pinned[0] = true;
        pinned[SEGMENTS - 1] = true;
    }

    public void update(Unit owner, Unit target) {
        if (owner == null || target == null || owner.dead() || target.dead()) return;

        points[0].set(owner.x, owner.y);
        points[SEGMENTS - 1].set(target.x, target.y);

        for (int i = 0; i < SEGMENTS; i++) {
            if (pinned[i]) continue;

            Vec2 velocity = new Vec2(points[i]).sub(oldPoints[i]).scl(DAMPING);
            velocity.y -= GRAVITY;

            oldPoints[i].set(points[i]);
            points[i].add(velocity);
        }

        for (int iter = 0; iter < ITERATIONS; iter++) {
            for (int i = 0; i < SEGMENTS - 1; i++) {
                Vec2 p1 = points[i];
                Vec2 p2 = points[i + 1];

                Vec2 delta = new Vec2(p2).sub(p1);
                float dist = delta.len();
                if (dist == 0) continue;

                float diff = (SEGMENT_LENGTH - dist) / dist;

                if (!pinned[i] && !pinned[i + 1]) {
                    Vec2 offset = delta.scl(0.5f * diff);
                    p1.sub(offset);
                    p2.add(offset);
                } else if (!pinned[i]) {
                    Vec2 offset = delta.scl(diff);
                    p1.sub(offset);
                } else if (!pinned[i + 1]) {
                    Vec2 offset = delta.scl(diff);
                    p2.add(offset);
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
}