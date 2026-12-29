import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import javax.tools.ToolProvider;

/** Run from the repository root with JDK 21. No network or launcher required. */
public class Build {
    static String sha256(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(Files.readAllBytes(path)));
    }

    static List<Path> files(Path root, String suffix) throws IOException {
        try (var paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(suffix)).sorted().toList();
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 2 || Runtime.version().feature() != 21)
            throw new IllegalArgumentException("JDK 21: java Build.java [libs] [new-output-dir]");
        Path libs = Path.of(args.length > 0 ? args[0] : "libs");
        var jars = new ArrayList<String>();
        for (String line : Files.readAllLines(Path.of("dependencies.sha256"))) {
            String[] item = line.split("  ", 2);
            Path jar = libs.resolve(item[1]);
            if (!Files.isRegularFile(jar) || !sha256(jar).equals(item[0]))
                throw new IOException("Missing or unexpected SHA-256: " + jar);
            jars.add(jar.toString());
        }
        Path out = args.length == 2 ? Files.createDirectory(Path.of(args[1]))
            : Files.createTempDirectory(Files.createDirectories(Path.of("build")), "local-");
        Path api = out.resolve("axiomclientapi.jar");
        try (var axiom = new ZipFile(jars.getFirst());
             var in = axiom.getInputStream(axiom.getEntry("META-INF/jars/axiomclientapi.jar"))) {
            Files.copy(in, api);
        }
        jars.add(api.toString());
        Path classes = Files.createDirectory(out.resolve("classes"));
        var opts = new ArrayList<>(List.of("--release", "21", "-proc:none", "-encoding", "UTF-8",
            "-classpath", String.join(File.pathSeparator, jars), "-d", classes.toString()));
        for (String dir : List.of("src/compileOnly/java", "src/main/java"))
            for (Path p : files(Path.of(dir), ".java")) opts.add(p.toString());
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, null, opts.toArray(String[]::new));
        if (status != 0) throw new IOException("javac failed: " + status);

        var entries = new TreeMap<String,Path>();
        for (Path p : files(classes.resolve("niuma/axiom"), ".class"))
            entries.put(classes.relativize(p).toString().replace('\\','/'), p);
        for (String name : List.of("fabric.mod.json", "niuma_axiom_tools.mixins.json"))
            entries.put(name, Path.of("src/main/resources", name));
        Path artifact = out.resolve("[Axiom附属]pp_AxiomTools-1.0.14-MC1.21.1.jar");
        try (var zip = new ZipOutputStream(Files.newOutputStream(artifact, StandardOpenOption.CREATE_NEW))) {
            for (var entry : entries.entrySet()) {
                var member = new ZipEntry(entry.getKey());
                member.setTime(0);
                zip.putNextEntry(member);
                Files.copy(entry.getValue(), zip);
                zip.closeEntry();
            }
        }
        System.out.println(sha256(artifact) + "  " + artifact);
    }
}
