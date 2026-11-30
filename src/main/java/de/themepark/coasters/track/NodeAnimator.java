package de.themepark.coasters.track;

import de.themepark.coasters.util.MathUtil;
import org.joml.Vector3d;

import java.util.*;

/** Plays TC-Coasters style node animations (e.g. moving switch tracks, drop tracks, tilt tracks). */
public final class NodeAnimator {
    private final TrackNetwork net;
    private final Map<TrackNode, Anim> running = new HashMap<>();

    private record Anim(Vector3d fromPos, Vector3d fromUp, Vector3d toPos, Vector3d toUp, int total, int[] elapsed) {}

    public NodeAnimator(TrackNetwork net) { this.net = net; }

    /** Animate all nodes that have an animation with this name. */
    public int play(Collection<TrackNode> nodes, String name, double seconds) {
        int n = 0;
        int ticks = Math.max(1, (int) Math.round(seconds * 20));
        for (TrackNode node : nodes) {
            TrackNode.NodeState st = node.animations().get(name);
            if (st == null) continue;
            running.put(node, new Anim(node.pos(), node.up(), new Vector3d(st.pos()), new Vector3d(st.up()), ticks, new int[]{0}));
            n++;
        }
        return n;
    }

    public void tick() {
        if (running.isEmpty()) return;
        List<TrackNode> changed = new ArrayList<>();
        for (var it = running.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Anim a = e.getValue();
            a.elapsed[0]++;
            double t = Math.min(1, a.elapsed[0] / (double) a.total);
            double s = t * t * (3 - 2 * t);
            net.setPosAndUpRaw(e.getKey(), MathUtil.lerp(a.fromPos, a.toPos, s), MathUtil.lerp(a.fromUp, a.toUp, s));
            changed.add(e.getKey());
            if (t >= 1) it.remove();
        }
        net.bulkUpdate(changed);
    }
}
