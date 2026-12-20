import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Сводка сохраняется после строк узлов. Пустой порог означает недоставку. */
final class Statistics {
    static String threshold(List<Long> times, int live, double fraction) {
        int index = (int) Math.ceil(live * fraction) - 1;
        return index < times.size() ? "" + times.get(index) : "";
    }

    static void save(
            BufferedWriter summary,
            BufferedWriter nodes,
            String run,
            String algorithm,
            int count,
            double[] scenario,
            long seed,
            int duration,
            int interval,
            int fanout,
            List<long[]> rows)
            throws IOException {
        // В строке идут номер узла, время, шесть счётчиков, признак отказа и старт.
        List<Long> times = new ArrayList<>();
        int live = 0;
        long[] totals = new long[8];
        for (long[] row : rows) {
            if (row[8] == 0) {
                live++;
                if (row[1] >= 0) times.add(row[1] - row[9]);
            }
            for (int k = 2; k < 8; k++) totals[k] += row[k];
            nodes.write(run + "," + row[0] + "," + (row[1] < 0 ? "" : row[1] - row[9]));
            for (int k = 2; k < 10; k++) nodes.write("," + row[k]);
            nodes.write("\n");
        }
        Collections.sort(times);
        String line =
                String.join(
                        ",",
                        run,
                        algorithm,
                        "" + count,
                        "" + scenario[0],
                        "" + scenario[1],
                        "" + seed,
                        "" + duration,
                        "" + interval,
                        "" + fanout,
                        "" + (int) scenario[2],
                        "" + live,
                        "" + times.size(),
                        "" + ((double) times.size() / live),
                        threshold(times, live, .5),
                        threshold(times, live, .9),
                        threshold(times, live, .99),
                        "" + totals[2],
                        "" + totals[3],
                        "" + totals[4],
                        "" + totals[5],
                        "" + totals[6],
                        "" + totals[7]);
        summary.write(line + "\n");
        summary.flush();
        nodes.flush();
        System.out.println(line);
    }
}
