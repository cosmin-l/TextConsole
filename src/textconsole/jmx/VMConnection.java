package textconsole.jmx;

import javax.management.MBeanServerConnection;
import javax.management.ObjectName;
import javax.management.remote.JMXConnectionNotification;
import javax.management.remote.JMXConnector;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;
import javax.management.remote.rmi.RMIConnectorServer;
import javax.rmi.ssl.SslRMIClientSocketFactory;
import java.io.IOException;
import java.lang.management.ClassLoadingMXBean;
import java.lang.management.CompilationMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.OperatingSystemMXBean;
import java.lang.management.RuntimeMXBean;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** A JMX connection to a target VM plus the platform MXBean proxies used by the tabs. */
public final class VMConnection {

    private final ConnectionSpec spec;
    private volatile JMXConnector connector;
    private volatile MBeanServerConnection mbsc;
    private volatile boolean connected;
    private volatile Runnable onConnectionLost;

    private MemoryMXBean memory;
    private ThreadMXBean threads;
    private com.sun.management.ThreadMXBean hotspotThreads;
    private ClassLoadingMXBean classLoading;
    private RuntimeMXBean runtime;
    private OperatingSystemMXBean os;
    private com.sun.management.OperatingSystemMXBean hotspotOs;
    private CompilationMXBean compilation;
    private List<GarbageCollectorMXBean> collectors = List.of();
    private List<MemoryPoolMXBean> pools = List.of();

    public VMConnection(ConnectionSpec spec) {
        this.spec = spec;
    }

    public ConnectionSpec spec() {
        return spec;
    }

    public void setOnConnectionLost(Runnable r) {
        this.onConnectionLost = r;
    }

    public synchronized void connect() throws Exception {
        close();
        switch (spec.kind()) {
            case SELF -> mbsc = ManagementFactory.getPlatformMBeanServer();
            case LOCAL -> {
                String address = LocalVMs.connectorAddress(spec.target());
                connector = JMXConnectorFactory.connect(new JMXServiceURL(address));
                mbsc = connector.getMBeanServerConnection();
            }
            case REMOTE -> {
                Map<String, Object> env = new HashMap<>();
                if (spec.user() != null && !spec.user().isEmpty()) {
                    env.put(JMXConnector.CREDENTIALS, new String[]{spec.user(), spec.password() == null ? "" : spec.password()});
                }
                if (spec.ssl()) {
                    SslRMIClientSocketFactory csf = new SslRMIClientSocketFactory();
                    env.put("com.sun.jndi.rmi.factory.socket", csf);
                    env.put(RMIConnectorServer.RMI_CLIENT_SOCKET_FACTORY_ATTRIBUTE, csf);
                }
                connector = JMXConnectorFactory.connect(toServiceUrl(spec.target()), env);
                mbsc = connector.getMBeanServerConnection();
            }
        }
        if (connector != null) {
            connector.addConnectionNotificationListener((n, hb) -> {
                if (JMXConnectionNotification.FAILED.equals(n.getType())
                        || JMXConnectionNotification.CLOSED.equals(n.getType())) {
                    markLost();
                }
            }, null, null);
        }
        createProxies();
        connected = true;
    }

    static JMXServiceURL toServiceUrl(String target) throws IOException {
        String t = target.trim();
        if (t.startsWith("service:jmx:")) return new JMXServiceURL(t);
        int colon = t.lastIndexOf(':');
        if (colon <= 0 || colon == t.length() - 1) {
            throw new IOException("Remote target must be <hostname>:<port> or service:jmx:<protocol>:<sap>");
        }
        String host = t.substring(0, colon);
        String port = t.substring(colon + 1);
        if (!port.matches("\\d+")) throw new IOException("Invalid port: " + port);
        if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]"; // IPv6
        return new JMXServiceURL("service:jmx:rmi:///jndi/rmi://" + host + ":" + port + "/jmxrmi");
    }

    private void createProxies() throws IOException {
        memory = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.MEMORY_MXBEAN_NAME, MemoryMXBean.class);
        threads = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.THREAD_MXBEAN_NAME, ThreadMXBean.class);
        classLoading = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.CLASS_LOADING_MXBEAN_NAME, ClassLoadingMXBean.class);
        runtime = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.RUNTIME_MXBEAN_NAME, RuntimeMXBean.class);
        os = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.OPERATING_SYSTEM_MXBEAN_NAME, OperatingSystemMXBean.class);
        hotspotOs = null;
        hotspotThreads = null;
        compilation = null;
        try {
            if (isInstanceOf(ManagementFactory.OPERATING_SYSTEM_MXBEAN_NAME, "com.sun.management.OperatingSystemMXBean")) {
                hotspotOs = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.OPERATING_SYSTEM_MXBEAN_NAME,
                        com.sun.management.OperatingSystemMXBean.class);
            }
        } catch (Exception ignored) { }
        try {
            if (isInstanceOf(ManagementFactory.THREAD_MXBEAN_NAME, "com.sun.management.ThreadMXBean")) {
                hotspotThreads = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.THREAD_MXBEAN_NAME,
                        com.sun.management.ThreadMXBean.class);
            }
        } catch (Exception ignored) { }
        try {
            if (mbsc.isRegistered(new ObjectName(ManagementFactory.COMPILATION_MXBEAN_NAME))) {
                compilation = ManagementFactory.newPlatformMXBeanProxy(mbsc, ManagementFactory.COMPILATION_MXBEAN_NAME, CompilationMXBean.class);
            }
        } catch (Exception ignored) { }
        refreshCollectorsAndPools();
    }

    /** Re-reads the set of garbage collectors and memory pools (they may change at runtime). */
    public synchronized void refreshCollectorsAndPools() throws IOException {
        List<GarbageCollectorMXBean> gcs = new ArrayList<>();
        for (ObjectName on : query(ManagementFactory.GARBAGE_COLLECTOR_MXBEAN_DOMAIN_TYPE + ",*")) {
            gcs.add(ManagementFactory.newPlatformMXBeanProxy(mbsc, on.getCanonicalName(), GarbageCollectorMXBean.class));
        }
        List<MemoryPoolMXBean> mps = new ArrayList<>();
        for (ObjectName on : query(ManagementFactory.MEMORY_POOL_MXBEAN_DOMAIN_TYPE + ",*")) {
            mps.add(ManagementFactory.newPlatformMXBeanProxy(mbsc, on.getCanonicalName(), MemoryPoolMXBean.class));
        }
        collectors = List.copyOf(gcs);
        pools = List.copyOf(mps);
    }

    private TreeSet<ObjectName> query(String pattern) throws IOException {
        try {
            return new TreeSet<>(mbsc.queryNames(new ObjectName(pattern), null));
        } catch (javax.management.MalformedObjectNameException e) {
            throw new IOException(e);
        }
    }

    private boolean isInstanceOf(String name, String className) {
        try {
            return mbsc.isInstanceOf(new ObjectName(name), className);
        } catch (Exception e) {
            return false;
        }
    }

    void markLost() {
        if (!connected) return;
        connected = false;
        Runnable r = onConnectionLost;
        if (r != null) r.run();
    }

    public synchronized void close() {
        connected = false;
        JMXConnector c = connector;
        connector = null;
        if (c != null) {
            try { c.close(); } catch (Exception ignored) { }
        }
    }

    public boolean isConnected() {
        return connected;
    }

    public MBeanServerConnection mbsc() { return mbsc; }
    public MemoryMXBean memory() { return memory; }
    public ThreadMXBean threads() { return threads; }
    public com.sun.management.ThreadMXBean hotspotThreads() { return hotspotThreads; }
    public ClassLoadingMXBean classLoading() { return classLoading; }
    public RuntimeMXBean runtime() { return runtime; }
    public OperatingSystemMXBean os() { return os; }
    public com.sun.management.OperatingSystemMXBean hotspotOs() { return hotspotOs; }
    public CompilationMXBean compilation() { return compilation; }
    public List<GarbageCollectorMXBean> collectors() { return collectors; }
    public List<MemoryPoolMXBean> pools() { return pools; }

    /** True if the throwable (or a cause) indicates the connection is gone. */
    public static boolean isConnectionFailure(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof IOException) return true;
            if (c.getCause() == c) break;
        }
        return false;
    }
}
