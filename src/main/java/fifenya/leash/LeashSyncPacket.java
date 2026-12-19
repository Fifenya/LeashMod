package fifenya.leash;

import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.net.Packet;

public class LeashSyncPacket extends Packet {
    public int[] targetIds = new int[0];
    public int[] ownerIds = new int[0];
    public int[] skins = new int[0];
    public boolean[] locked = new boolean[0];
    public boolean[] shorten = new boolean[0];
    public float[] lockX = new float[0];
    public float[] lockY = new float[0];

    @Override
    public void write(Writes write) {
        write.s(targetIds.length);
        for (int i = 0; i < targetIds.length; i++) {
            write.i(targetIds[i]);
            write.i(ownerIds[i]);
            write.b(skins[i]);
            write.b(locked[i] ? 1 : 0);
            write.b(shorten[i] ? 1 : 0);
            write.f(lockX[i]);
            write.f(lockY[i]);
        }
    }

    @Override
    public void read(Reads read) {
        int n = read.s();
        targetIds = new int[n];
        ownerIds = new int[n];
        skins = new int[n];
        locked = new boolean[n];
        shorten = new boolean[n];
        lockX = new float[n];
        lockY = new float[n];
        for (int i = 0; i < n; i++) {
            targetIds[i] = read.i();
            ownerIds[i] = read.i();
            skins[i] = read.b();
            locked[i] = read.b() == 1;
            shorten[i] = read.b() == 1;
            lockX[i] = read.f();
            lockY[i] = read.f();
        }
    }

    @Override
    public void handleClient() {
        LeashManager.handleSync(targetIds, ownerIds, skins, locked, shorten, lockX, lockY);
    }
}