package powergridminimap;

import arc.math.geom.Point2;
import arc.struct.IntQueue;
import arc.struct.IntSeq;

/** Nearest powered tiles on an obstacle-free grid. Both inputs must be nonempty. */
final class ReconnectSearch{
    record Pair(int from, int to){}

    private ReconnectSearch(){
    }

    static Pair closest(IntSeq from, IntSeq to){
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        for(IntSeq points : new IntSeq[]{from, to}){
            for(int i = 0; i < points.size; i++){
                int pos = points.get(i);
                minX = Math.min(minX, Point2.x(pos));
                minY = Math.min(minY, Point2.y(pos));
                maxX = Math.max(maxX, Point2.x(pos));
                maxY = Math.max(maxY, Point2.y(pos));
            }
        }

        // A shortest path never leaves the endpoint box. Avoid allocating it for sparse grids.
        int width = maxX - minX + 1, height = maxY - minY + 1;
        if((long)from.size * to.size <= (long)width * height){
            return nearestPair(from, to);
        }
        return flood(from, to, minX, minY, width, height);
    }

    static Pair nearestPair(IntSeq from, IntSeq to){
        int best = Integer.MAX_VALUE, source = 0, target = 0;
        for(int i = 0; i < from.size; i++){
            int a = from.get(i);
            int x = Point2.x(a), y = Point2.y(a);
            for(int j = 0; j < to.size; j++){
                int b = to.get(j);
                int dx = Point2.x(b) - x, dy = Point2.y(b) - y;
                int distance = Math.abs(dx) + Math.abs(dy);
                if(distance < best || (distance == best && a == source &&
                    earlier(dx, dy, Point2.x(target) - x, Point2.y(target) - y))){
                    best = distance;
                    source = a;
                    target = b;
                }
            }
        }
        return new Pair(source, target);
    }

    // BFS visits equal distances in seed order, then lexicographic path order (+x, -x, +y, -y).
    // The first shortest path to any given tile takes all its horizontal steps first.
    private static boolean earlier(int dx, int dy, int oldX, int oldY){
        if(dx == oldX) return dy > oldY;
        if(dx > 0 || oldX > 0) return dx > oldX;
        return dx < oldX;
    }

    private static final int[] stepX = {1, -1, 0, 0};
    private static final int[] stepY = {0, 0, 1, -1};

    static Pair flood(IntSeq from, IntSeq to, int minX, int minY, int width, int height){
        // -1 = target, 0 = unseen, positive = one-based index of the first seed to reach the tile.
        int[] owner = new int[width * height];
        IntQueue queue = new IntQueue();
        for(int i = 0; i < to.size; i++){
            int pos = to.get(i);
            owner[Point2.x(pos) - minX + (Point2.y(pos) - minY) * width] = -1;
        }
        for(int i = 0; i < from.size; i++){
            int pos = from.get(i);
            int index = Point2.x(pos) - minX + (Point2.y(pos) - minY) * width;
            if(owner[index] == -1) return new Pair(pos, pos);
            if(owner[index] != 0) continue;
            owner[index] = i + 1;
            queue.addLast(index);
        }
        while(queue.size > 0){
            int cell = queue.removeFirst();
            int x = cell % width, y = cell / width;
            for(int d = 0; d < 4; d++){
                int nx = x + stepX[d], ny = y + stepY[d];
                if(nx < 0 || ny < 0 || nx >= width || ny >= height) continue;
                int next = nx + ny * width;
                if(owner[next] == -1){
                    return new Pair(from.get(owner[cell] - 1), Point2.pack(nx + minX, ny + minY));
                }
                if(owner[next] != 0) continue;
                owner[next] = owner[cell];
                queue.addLast(next);
            }
        }
        throw new IllegalStateException("Unreachable target on a connected rectangle");
    }
}
