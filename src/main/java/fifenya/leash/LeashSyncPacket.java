package fifenya.leash;

import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.net.Packet;

public class LeashSyncPacket extends Packet {
    public int[] targetIds = new int[0];
    public int[] ownerIds = new int[0];

    @Override
    public void write(Writes write) {
        write.s(targetIds.length);
        for (int i = 0; i < targetIds.length; i++) {
            write.i(targetIds[i]);
            write.i(ownerIds[i]);
        }
    }

    @Override
    public void read(Reads read) {
        int n = read.s();
        targetIds = new int[n];
        ownerIds = new int[n];
        for (int i = 0; i < n; i++) {
            targetIds[i] = read.i();
            ownerIds[i] = read.i();
        }
    }

    @Override
    public void handleClient() {
        LeashManager.handleSync(targetIds, ownerIds);
    }
}