package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

import java.util.ArrayList;
import java.util.List;

import org.jboss.arquillian.config.descriptor.api.ArquillianDescriptor;
import org.jboss.arquillian.config.descriptor.api.ContainerDef;
import org.jboss.arquillian.config.descriptor.api.GroupDef;
import org.jboss.arquillian.core.api.annotation.Observes;
import org.jboss.arquillian.test.spi.event.suite.AfterSuite;

/**
 * Replaces the fixed ports in the Arquillian container definitions with free ports from {@link PortRegistry}, and
 * releases all the ports of the test JVM at the end of the suite.
 * <p>
 * The descriptor is rewritten by default, which is what allows several modules to run in parallel (<code>mvn -T</code>).
 * Use <code>-Dts.dynamic.ports=false</code> to get the fixed ports from <code>arquillian.xml</code> back, e.g. to run
 * against an already running server.
 */
public class PortAllocationObserver {

    public static final String ENABLED_PROPERTY = "ts.dynamic.ports";

    private static final String HTTP_ARG = "-Djboss.http.port=";
    private static final String PORT_OFFSET_ARG_REGEX = "-Djboss\\.socket\\.binding\\.port-offset=\\S+";

    public void rewriteDescriptor(@Observes(precedence = 100) ArquillianDescriptor descriptor) {
        if (isEnabled()) {
            apply(descriptor, PortRegistry.getInstance());
        }
    }

    static boolean isEnabled() {
        final String explicit = System.getProperty(ENABLED_PROPERTY);
        return explicit == null || Boolean.parseBoolean(explicit);
    }

    /**
     * Runs after the other {@link AfterSuite} observers (higher precedence runs first), so that the ports are still
     * reserved while the server stops.
     */
    public void releaseAllPorts(@Observes(precedence = -100) AfterSuite event) {
        PortRegistry.getInstance().releaseAll();
    }

    static void apply(ArquillianDescriptor descriptor, PortRegistry registry) {
        List<ContainerDef> containers = new ArrayList<>(descriptor.getContainers());
        for (GroupDef group : descriptor.getGroups()) {
            containers.addAll(group.getGroupContainers());
        }
        for (ContainerDef container : containers) {
            apply(container, registry);
        }
    }

    private static void apply(ContainerDef container, PortRegistry registry) {
        String vmArgs = container.getContainerProperty("javaVmArguments");
        if (vmArgs != null && vmArgs.contains(HTTP_ARG)) {
            return; // already rewritten, the same container can be listed in a group and at the top level
        }
        String prefix = container.getContainerName() + ".";
        int management = registry.reserve(prefix + "management-http");

        container.overrideProperty("managementPort", String.valueOf(management));
        if (container.getContainerProperty("waitForPorts") != null) {
            container.overrideProperty("waitForPorts", String.valueOf(management));
        }
        // a port clash must fail the run instead of silently using another module's server
        container.overrideProperty("allowConnectingToRunningServer", "false");

        // the ports are unique now, an offset would only move them to a port that has not been checked
        String args = vmArgs == null ? "" : vmArgs.replaceAll(PORT_OFFSET_ARG_REGEX, "").trim();
        args += " " + HTTP_ARG + registry.reserve(prefix + "http")
                + " -Djboss.https.port=" + registry.reserve(prefix + "https")
                + " -Djboss.management.http.port=" + management
                + " -Djboss.management.https.port=" + registry.reserve(prefix + "management-https");
        container.overrideProperty("javaVmArguments", args.trim());
    }
}
