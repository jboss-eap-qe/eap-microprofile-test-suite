package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Hands out free TCP ports and remembers them until they are released, which happens at the end of the test run.
 * <p>
 * A port is picked by asking the OS for an ephemeral one. To make this safe for parallel test JVMs (e.g.
 * <code>mvn -T</code>), the port is then claimed with an exclusive {@link FileLock} on
 * <code>&lt;lockDir&gt;/&lt;port&gt;.lock</code>. The lock is held until the reservation is released or the JVM exits (the
 * OS drops it if the JVM crashes), so no other test JVM using the same lock directory can be given the same port. The lock
 * file also contains a description of the owner, which helps to find out who holds a port.
 * <p>
 * Every {@link #reserve(String)} call returns a new port, so two callers can never end up with the same one.
 */
public final class PortRegistry {

    private static final int MAX_ATTEMPTS = 200;
    private static final PortRegistry INSTANCE = new PortRegistry(
            Paths.get(System.getProperty("ts.ports.lock.dir", System.getProperty("java.io.tmpdir")), "ts-ports"));

    private final Path lockDir;
    private final List<Entry> reservations = new ArrayList<>();

    PortRegistry(Path lockDir) {
        this.lockDir = lockDir;
    }

    public static PortRegistry getInstance() {
        return INSTANCE;
    }

    /**
     * Reserves a new free port.
     *
     * @param label describes what the port is for, it is only written to the lock file to find out who holds the port
     * @return the reserved port, which stays reserved until {@link #releaseAll()} is called or the JVM exits
     */
    public synchronized int reserve(String label) {
        Entry entry = allocate(label);
        reservations.add(entry);
        return entry.reservation.getPort();
    }

    /**
     * Releases all ports held by this registry.
     */
    public synchronized void releaseAll() {
        reservations.forEach(Entry::close);
        reservations.clear();
    }

    /**
     * @return a copy of all currently held reservations
     */
    public synchronized List<PortReservation> snapshot() {
        List<PortReservation> result = new ArrayList<>();
        reservations.forEach(e -> result.add(e.reservation));
        return result;
    }

    private Entry allocate(String label) {
        try {
            Files.createDirectories(lockDir);
            for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
                int port;
                try (ServerSocket socket = new ServerSocket(0)) {
                    port = socket.getLocalPort();
                }
                Entry entry = tryLock(port, label);
                if (entry != null) {
                    return entry;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot reserve a port for " + label, e);
        }
        throw new IllegalStateException(
                "Cannot find a free port for " + label + " in " + MAX_ATTEMPTS + " attempts");
    }

    private Entry tryLock(int port, String label) throws IOException {
        FileChannel channel = FileChannel.open(lockDir.resolve(port + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock lock;
        try {
            lock = channel.tryLock();
        } catch (OverlappingFileLockException e) {
            // already held by this JVM (e.g. another registry instance)
            lock = null;
        }
        if (lock == null) {
            channel.close();
            return null;
        }
        String owner = String.format("pid=%d dir=%s label=%s%n", ProcessHandle.current().pid(),
                System.getProperty("user.dir"), label);
        channel.truncate(0);
        channel.write(ByteBuffer.wrap(owner.getBytes(StandardCharsets.UTF_8)), 0);
        return new Entry(new PortReservation(label, port), channel, lock);
    }

    private static final class Entry {
        private final PortReservation reservation;
        private final FileChannel channel;
        private final FileLock lock;

        private Entry(PortReservation reservation, FileChannel channel, FileLock lock) {
            this.reservation = reservation;
            this.channel = channel;
            this.lock = lock;
        }

        private void close() {
            try {
                lock.release();
            } catch (IOException ignored) {
                // closing the channel below releases the lock anyway
            }
            try {
                channel.close();
            } catch (IOException ignored) {
                // nothing left to do
            }
        }
    }
}
