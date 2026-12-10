package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

import org.jboss.arquillian.core.spi.LoadableExtension;

/**
 * Client side Arquillian extension registering {@link PortAllocationObserver}, which makes it possible to run several test
 * JVMs (modules) at the same time.
 */
public class PortAllocationExtension implements LoadableExtension {

    @Override
    public void register(ExtensionBuilder builder) {
        builder.observer(PortAllocationObserver.class);
    }
}
