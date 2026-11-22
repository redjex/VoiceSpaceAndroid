import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Paired A,B,B,A,... runs of two compiled variants in one JVM. ONNX Runtime is shared through the parent loader.
 *  java Pair MODE MODELS AUDIO CACHE WARMUPS ROUNDS DUMP_PREFIX NAME=CLASSES [NAME=CLASSES] */
public final class Pair {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        int warmups = Integer.parseInt(args[4]), rounds = Integer.parseInt(args[5]);
        List<String> names = new ArrayList<>(); List<Method> runs = new ArrayList<>();
        for (int i = 7; i < args.length; i++) {
            String[] part = args[i].split("=", 2);
            URLClassLoader loader = new URLClassLoader(new URL[]{new File(part[1]).toURI().toURL()}, Pair.class.getClassLoader());
            names.add(part[0]);
            runs.add(loader.loadClass("com.voicespace.app.PipeBench").getMethod("run", String.class, String.class, String.class, String.class, String.class));
        }
        Map<String, List<Map<String, Object>>> all = new LinkedHashMap<>();
        for (String name : names) all.put(name, new ArrayList<>());
        for (int round = -warmups; round < rounds; round++) {
            for (int j = 0; j < names.size(); j++) {
                int v = (round + warmups) % 2 == 0 ? j : names.size() - 1 - j;
                @SuppressWarnings("unchecked") Map<String, Object> result = (Map<String, Object>) runs.get(v).invoke(null,
                        mode, args[1], args[2], args[3], args[6].equals("-") ? null : args[6] + names.get(v) + ".tsv");
                System.out.println((round < 0 ? "warmup " : "run ") + names.get(v) + " " + result);
                if (round >= 0) all.get(names.get(v)).add(result);
            }
        }
        for (String name : names) {
            List<Map<String, Object>> list = all.get(name);
            if (list.isEmpty()) continue;
            StringBuilder line = new StringBuilder("SUMMARY " + name + " n=" + list.size());
            for (String key : list.get(0).keySet()) {
                if (!(list.get(0).get(key) instanceof Double)) {
                    java.util.Set<Object> distinct = new java.util.LinkedHashSet<>();
                    for (Map<String, Object> r : list) distinct.add(r.get(key));
                    line.append(" ").append(key).append("=").append(distinct); continue;
                }
                double[] values = new double[list.size()];
                for (int i = 0; i < values.length; i++) values[i] = (Double) list.get(i).get(key);
                Arrays.sort(values);
                double median = values.length % 2 == 1 ? values[values.length / 2] : (values[values.length / 2 - 1] + values[values.length / 2]) / 2;
                line.append(String.format(java.util.Locale.ROOT, " %s=%.3f[%.3f..%.3f]", key, median, values[0], values[values.length - 1]));
            }
            System.out.println(line);
        }
    }
}
