package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

/**
 * Entry point for tests and setup tasks that need a free port.
 * <p>
 * Every call reserves a new port, which stays reserved until the test JVM ends (see {@link PortAllocationObserver}), so
 * test classes never get the same port. Keep the port in a field if it is needed more than once.
 * <p>
 * Example: <code>private static final int KEYCLOAK_PORT = Ports.reserve("keycloak-http");</code>
 */
public final class Ports {

    private Ports() {
    }

    /**
     * @param label describes what the port is for, it only helps to find out who holds the port
     * @return a free port, which no other test JVM using the same lock directory gets
     */
    public static int reserve(String label) {
        return PortRegistry.getInstance().reserve(label);
    }
}
