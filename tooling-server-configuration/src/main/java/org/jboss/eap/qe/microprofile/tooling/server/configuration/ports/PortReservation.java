package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

/**
 * Immutable record of a single port reserved through {@link PortRegistry}.
 */
public final class PortReservation {

    private final String label;
    private final int port;

    PortReservation(String label, int port) {
        this.label = label;
        this.port = port;
    }

    /**
     * @return what the port is for, e.g. <code>jboss.http</code>
     */
    public String getLabel() {
        return label;
    }

    /**
     * @return the reserved port number
     */
    public int getPort() {
        return port;
    }

    @Override
    public String toString() {
        return label + "=" + port;
    }
}
