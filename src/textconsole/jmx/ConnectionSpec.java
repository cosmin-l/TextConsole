package textconsole.jmx;

/**
 * Describes what to connect to.
 *
 * @param kind     SELF (this JVM), LOCAL (attach by pid) or REMOTE (JMX service URL / host:port)
 * @param target   pid for LOCAL, "host:port" or "service:jmx:..." URL for REMOTE
 * @param user     optional user name for remote connections
 * @param password optional password for remote connections
 * @param ssl      use an SSL socket factory for the RMI registry/connection
 * @param label    human readable name, e.g. the main class of a local process
 */
public record ConnectionSpec(Kind kind, String target, String user, String password, boolean ssl, String label) {

    public enum Kind { SELF, LOCAL, REMOTE }

    public static ConnectionSpec self() {
        return new ConnectionSpec(Kind.SELF, String.valueOf(ProcessHandle.current().pid()), null, null, false,
                "TextConsole (this process)");
    }

    public static ConnectionSpec local(String pid, String label) {
        return new ConnectionSpec(Kind.LOCAL, pid, null, null, false, label);
    }

    public static ConnectionSpec remote(String target, String user, String password, boolean ssl) {
        return new ConnectionSpec(Kind.REMOTE, target, user, password, ssl, target);
    }

    /** Parses a command line target the way jconsole does: a pid, host:port or a JMX service URL. */
    public static ConnectionSpec parse(String arg) {
        if (arg.matches("\\d+")) {
            if (arg.equals(String.valueOf(ProcessHandle.current().pid()))) return self();
            for (LocalVMs.LocalVM vm : LocalVMs.list()) {
                if (vm.pid().equals(arg)) return local(arg, vm.displayName());
            }
            return local(arg, "pid " + arg);
        }
        return remote(arg, null, null, false);
    }

    public String displayName() {
        return switch (kind) {
            case SELF -> label + " [pid " + target + "]";
            case LOCAL -> (label == null || label.isBlank() ? "pid " + target : label) + " [pid " + target + "]";
            case REMOTE -> (user != null && !user.isEmpty() ? user + "@" : "") + target;
        };
    }
}
