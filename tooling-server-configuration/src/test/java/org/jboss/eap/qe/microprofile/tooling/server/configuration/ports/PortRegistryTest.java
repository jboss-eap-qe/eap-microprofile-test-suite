package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PortRegistryTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private PortRegistry registry;

    @Before
    public void setUp() throws IOException {
        Path lockDir = folder.newFolder("locks").toPath();
        registry = new PortRegistry(lockDir);
    }

    @After
    public void tearDown() {
        registry.releaseAll();
    }

    @Test
    public void everyReservationGetsADistinctPortEvenForTheSameLabel() {
        Set<Integer> ports = new HashSet<>();
        for (int i = 0; i < 10; i++) {
            assertTrue("duplicate port", ports.add(registry.reserve("http")));
        }
        assertEquals(10, registry.snapshot().size());
    }

    @Test
    public void reservedPortIsUsable() throws IOException {
        int port = registry.reserve("http");
        try (ServerSocket socket = new ServerSocket(port)) {
            assertEquals(port, socket.getLocalPort());
        }
    }

    @Test
    public void reservedPortIsLockedUntilReleased() throws IOException {
        int port = registry.reserve("http");
        Path lockFile = folder.getRoot().toPath().resolve("locks").resolve(port + ".lock");

        assertTrue("held lock expected", isLocked(lockFile));

        registry.releaseAll();

        assertTrue(registry.snapshot().isEmpty());
        assertFalse("lock should be released", isLocked(lockFile));
    }

    private static boolean isLocked(Path lockFile) throws IOException {
        try (FileChannel channel = FileChannel.open(lockFile, StandardOpenOption.WRITE)) {
            FileLock lock = channel.tryLock();
            if (lock == null) {
                return true;
            }
            lock.release();
            return false;
        } catch (OverlappingFileLockException e) {
            return true;
        }
    }

    @Test
    public void concurrentReservationsAreDistinct() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 64; i++) {
                final String name = "port-" + i;
                Callable<Integer> task = () -> registry.reserve(name);
                futures.add(executor.submit(task));
            }
            Set<Integer> ports = new HashSet<>();
            for (Future<Integer> future : futures) {
                assertTrue("duplicate port", ports.add(future.get()));
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
