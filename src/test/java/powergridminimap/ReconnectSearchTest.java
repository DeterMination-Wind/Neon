package powergridminimap;

import arc.math.geom.Point2;
import arc.struct.IntSeq;

import java.util.ArrayDeque;
import java.util.Random;

public final class ReconnectSearchTest{
    public static void main(String[] args){
        // All nonempty ordered seed subsets, crossed with all nonempty target sets.
        enumerateSeeds(new IntSeq(), 0);
        Random random = new Random(0xB0A4DL);
        for(int i = 0; i < 2000; i++){
            int width = 1 + random.nextInt(32), height = 1 + random.nextInt(32);
            IntSeq from = points(random, width, height);
            IntSeq to = points(random, width, height);
            verify(from, to, width, height);
        }
    }

    private static void enumerateSeeds(IntSeq from, int mask){
        if(mask != 0){
            for(int subset = 1; subset < 64; subset++){
                IntSeq to = new IntSeq();
                for(int i = 0; i < 6; i++){
                    if((subset & (1 << i)) != 0) to.add(Point2.pack(i % 3, i / 3));
                }
                verify(from, to, 3, 2);
            }
        }
        for(int i = 0; i < 6; i++){
            if((mask & (1 << i)) != 0) continue;
            from.add(Point2.pack(i % 3, i / 3));
            enumerateSeeds(from, mask | (1 << i));
            from.pop();
        }
    }

    private static IntSeq points(Random random, int width, int height){
        IntSeq points = new IntSeq();
        for(int i = 1 + random.nextInt(40); i > 0; i--){
            points.add(Point2.pack(random.nextInt(width), random.nextInt(height)));
        }
        return points;
    }

    private static void verify(IntSeq from, IntSeq to, int width, int height){
        ReconnectSearch.Pair expected = reference(from, to, width, height);
        ReconnectSearch.Pair direct = ReconnectSearch.nearestPair(from, to);
        ReconnectSearch.Pair flood = ReconnectSearch.flood(from, to, 0, 0, width, height);
        ReconnectSearch.Pair actual = ReconnectSearch.closest(from, to);
        if(!expected.equals(direct) || !expected.equals(flood) || !expected.equals(actual)){
            throw new AssertionError(from + " -> " + to + " expected " + expected
                + ", direct " + direct + ", flood " + flood + ", selected " + actual);
        }
    }

    // Original FIFO semantics on the entire world, with predecessor tracing on dequeue.
    private static ReconnectSearch.Pair reference(IntSeq from, IntSeq to, int width, int height){
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int[] parent = new int[width * height];
        java.util.Arrays.fill(parent, -1);
        for(int i = 0; i < from.size; i++){
            int pos = from.get(i);
            int index = Point2.x(pos) + width * Point2.y(pos);
            if(parent[index] != -1) continue;
            parent[index] = index;
            queue.add(index);
        }
        while(!queue.isEmpty()){
            int here = queue.remove();
            int x = here % width, y = here / width;
            int pos = Point2.pack(x, y);
            if(to.contains(pos)){
                int seed = here;
                while(parent[seed] != seed) seed = parent[seed];
                return new ReconnectSearch.Pair(Point2.pack(seed % width, seed / width), pos);
            }
            int[] neighbors = {x + 1 < width ? here + 1 : -1, x > 0 ? here - 1 : -1,
                y + 1 < height ? here + width : -1, y > 0 ? here - width : -1};
            for(int next : neighbors){
                if(next == -1 || parent[next] != -1) continue;
                parent[next] = here;
                queue.add(next);
            }
        }
        throw new AssertionError("Empty input");
    }
}
