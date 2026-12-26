package textconsole.jmx;

import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;

/** Discovers local Java processes through the Attach API, like JConsole's "Local Process" list. */
public final class LocalVMs {
    private LocalVMs() {}

    public record LocalVM(String pid, String displayName, boolean self) {}

    private static final String LOCAL_CONNECTOR_ADDRESS = "com.sun.management.jmxremote.localConnectorAddress";

    /** Lists local VMs. Never throws: if the Attach API is missing only this process is returned. */
    public static List<LocalVM> list() {
        String selfPid = String.valueOf(ProcessHandle.current().pid());
        List<LocalVM> out = new ArrayList<>();
        out.add(new LocalVM(selfPid, "TextConsole (this process)", true));
        try {
            for (VirtualMachineDescriptor d : VirtualMachine.list()) {
                if (d.id().equals(selfPid)) continue;
                String name = d.displayName();
                if (name == null || name.isBlank()) name = commandOf(d.id());
                out.add(new LocalVM(d.id(), name, false));
            }
        } catch (Throwable ignored) {
            // jdk.attach not available (JRE) - only "self" can be monitored locally
        }
        out.sort(Comparator.comparing((LocalVM v) -> !v.self()).thenComparing(v -> v.displayName().toLowerCase()));
        return out;
    }

    private static String commandOf(String pid) {
        try {
            return ProcessHandle.of(Long.parseLong(pid))
                    .flatMap(p -> p.info().command())
                    .orElse("<unknown>");
        } catch (Exception e) {
            return "<unknown>";
        }
    }

    /**
     * Attaches to the VM and returns its local JMX connector address, starting the local
     * management agent if necessary (same as JConsole does).
     */
    public static String connectorAddress(String pid) throws Exception {
        VirtualMachine vm = VirtualMachine.attach(pid);
        try {
            Properties agentProps = vm.getAgentProperties();
            String address = agentProps.getProperty(LOCAL_CONNECTOR_ADDRESS);
            if (address == null) {
                address = vm.startLocalManagementAgent();
            }
            return address;
        } finally {
            vm.detach();
        }
    }
}
