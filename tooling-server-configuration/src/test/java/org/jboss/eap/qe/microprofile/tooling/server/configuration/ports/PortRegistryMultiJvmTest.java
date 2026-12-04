package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Starts several JVMs, which reserve ports at the same time using the same lock directory, and checks that no port is
 * handed out twice. This is the situation of parallel Maven modules (<code>mvn -T</code>).
 */
public class PortRegistryMultiJvmTest {

    private static final int JVMS = 6;
    private static final int PORTS_PER_JVM = 25;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void parallelJvmsGetDistinctPorts() throws Exception {
        Path lockDir = folder.newFolder("locks").toPath();
        String javaBin = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";

        List<Process> processes = new ArrayList<>();
        for (int i = 0; i < JVMS; i++) {
            processes.add(new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
                    Reserver.class.getName(), lockDir.toString(), String.valueOf(PORTS_PER_JVM))
                    .redirectErrorStream(true).start());
        }

        Set<String> ports = new HashSet<>();
        for (Process process : processes) {
            for (String line : readLines(process)) {
                assertTrue("duplicate port " + line, ports.add(line));
            }
            assertEquals(0, process.waitFor());
        }
        assertEquals(JVMS * PORTS_PER_JVM, ports.size());
    }

    private static List<String> readLines(Process process) throws IOException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        }
        return lines;
    }

    /**
     * Reserves the ports, prints them and keeps them reserved until all the JVMs have most likely finished, so the
     * reservations of the JVMs overlap.
     */
    public static final class Reserver {
        public static void main(String[] args) throws Exception {
            PortRegistry registry = new PortRegistry(java.nio.file.Paths.get(args[0]));
            int count = Integer.parseInt(args[1]);
            for (int i = 0; i < count; i++) {
                System.out.println(registry.reserve("port-" + i));
            }
            Thread.sleep(2000);
            registry.releaseAll();
        }
    }
}
