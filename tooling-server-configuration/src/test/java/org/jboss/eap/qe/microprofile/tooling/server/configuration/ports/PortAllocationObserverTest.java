package org.jboss.eap.qe.microprofile.tooling.server.configuration.ports;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.file.Path;

import org.jboss.arquillian.config.descriptor.api.ArquillianDescriptor;
import org.jboss.arquillian.config.descriptor.api.ContainerDef;
import org.jboss.shrinkwrap.descriptor.api.Descriptors;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class PortAllocationObserverTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private PortRegistry registry;

    private String savedDynamicPorts;
    private String savedBootable;

    @Before
    public void setUp() throws IOException {
        Path lockDir = folder.newFolder("locks").toPath();
        registry = new PortRegistry(lockDir);
        savedDynamicPorts = System.getProperty(PortAllocationObserver.ENABLED_PROPERTY);
        savedBootable = System.getProperty("ts.bootable");
        System.clearProperty(PortAllocationObserver.ENABLED_PROPERTY);
        System.clearProperty("ts.bootable");
    }

    @After
    public void tearDown() {
        registry.releaseAll();
        restore(PortAllocationObserver.ENABLED_PROPERTY, savedDynamicPorts);
        restore("ts.bootable", savedBootable);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    @Test
    public void enabledByDefault() {
        assertTrue(PortAllocationObserver.isEnabled());
    }

    @Test
    public void canBeDisabledExplicitly() {
        System.setProperty(PortAllocationObserver.ENABLED_PROPERTY, "false");
        assertFalse(PortAllocationObserver.isEnabled());
    }

    @Test
    public void enabledByDefaultForBootableJar() {
        System.setProperty("ts.bootable", "");
        assertTrue(PortAllocationObserver.isEnabled());
    }

    @Test
    public void containerPortsAreReplacedWithReservedOnes() {
        ArquillianDescriptor descriptor = Descriptors.create(ArquillianDescriptor.class);
        descriptor.group("container-group").container("jboss")
                .property("managementPort", "9990")
                .property("waitForPorts", "9990")
                .property("allowConnectingToRunningServer", "true")
                .property("javaVmArguments", "-server -Xmx512m");
        descriptor.group("container-group").container("jboss-manual").setMode("manual")
                .property("managementPort", "19990")
                .property("javaVmArguments", "-server -Djboss.socket.binding.port-offset=10000 -Xmx256m");

        PortAllocationObserver.apply(descriptor, registry);

        ContainerDef jboss = container(descriptor, "jboss");
        int management = reserved("jboss.management-http");
        assertEquals(String.valueOf(management), jboss.getContainerProperty("managementPort"));
        assertEquals(String.valueOf(management), jboss.getContainerProperty("waitForPorts"));
        assertEquals("false", jboss.getContainerProperty("allowConnectingToRunningServer"));
        String vmArgs = jboss.getContainerProperty("javaVmArguments");
        assertTrue(vmArgs, vmArgs.contains("-server -Xmx512m"));
        assertTrue(vmArgs, vmArgs.contains("-Djboss.http.port=" + reserved("jboss.http")));
        assertTrue(vmArgs, vmArgs.contains("-Djboss.https.port=" + reserved("jboss.https")));
        assertTrue(vmArgs, vmArgs.contains("-Djboss.management.http.port=" + management));

        ContainerDef manual = container(descriptor, "jboss-manual");
        assertNotEquals(jboss.getContainerProperty("managementPort"), manual.getContainerProperty("managementPort"));
        assertFalse(manual.getContainerProperty("javaVmArguments").contains("port-offset"));
        assertTrue(manual.getContainerProperty("javaVmArguments").contains("-Xmx256m"));
    }

    @Test
    public void applyingTwiceKeepsTheSamePorts() {
        ArquillianDescriptor descriptor = Descriptors.create(ArquillianDescriptor.class);
        descriptor.group("container-group").container("jboss").property("managementPort", "9990");

        PortAllocationObserver.apply(descriptor, registry);
        String first = container(descriptor, "jboss").getContainerProperty("javaVmArguments");
        PortAllocationObserver.apply(descriptor, registry);

        assertEquals(first, container(descriptor, "jboss").getContainerProperty("javaVmArguments"));
    }

    private int reserved(String label) {
        return registry.snapshot().stream().filter(r -> label.equals(r.getLabel())).findFirst().get().getPort();
    }

    private static ContainerDef container(ArquillianDescriptor descriptor, String name) {
        return descriptor.getGroups().get(0).getGroupContainers().stream()
                .filter(c -> name.equals(c.getContainerName())).findFirst().get();
    }
}
