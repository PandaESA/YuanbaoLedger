import com.sun.jdi.Bootstrap;
import com.sun.jdi.Location;
import com.sun.jdi.ReferenceType;
import com.sun.jdi.VMDisconnectedException;
import com.sun.jdi.VirtualMachine;
import com.sun.jdi.connect.AttachingConnector;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.ClassPrepareEvent;
import com.sun.jdi.event.Event;
import com.sun.jdi.event.EventSet;
import com.sun.jdi.event.VMDisconnectEvent;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.ClassPrepareRequest;
import com.sun.jdi.request.EventRequest;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Host JVM only. Pauses the actual debug APK's worker; never included in Android sources. */
public final class LedgerGenerationGate {
    private static final String TYPE = "com.yuanbao.ledger.ui.ExportSnapshotFile";
    private static void install(VirtualMachine vm, ReferenceType type, String method, int line) throws Exception {
        Location location = type.locationsOfLine(line).stream()
            .filter(value -> value.method().name().equals(method)).findFirst()
            .orElseThrow(() -> new IllegalStateException("No " + type.name() + "." + method + " location at " + line));
        BreakpointRequest request = vm.eventRequestManager().createBreakpointRequest(location);
        request.addCountFilter(1);
        request.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
        request.enable();
    }
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]), line = Integer.parseInt(args[1]);
        String typeName = args.length > 2 ? args[2] : TYPE;
        String method = args.length > 3 ? args[3] : "create";
        AttachingConnector connector = Bootstrap.virtualMachineManager().attachingConnectors().stream()
            .filter(value -> value.name().equals("com.sun.jdi.SocketAttach")).findFirst().orElseThrow();
        Map<String, com.sun.jdi.connect.Connector.Argument> options = connector.defaultArguments();
        options.get("hostname").setValue("127.0.0.1");
        options.get("port").setValue(Integer.toString(port));
        options.get("timeout").setValue("10000");
        VirtualMachine vm = connector.attach(options);
        try {
            ClassPrepareRequest prepared = vm.eventRequestManager().createClassPrepareRequest();
            prepared.addClassFilter(typeName);
            prepared.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
            prepared.enable();
            for (ReferenceType type : vm.classesByName(typeName)) if (type.isPrepared()) install(vm,type,method,line);
            System.out.println("ARMED");
            long end = System.nanoTime() + 120_000_000_000L;
            while (System.nanoTime() < end) {
                EventSet events = vm.eventQueue().remove(1000);
                if (events == null) continue;
                for (Event event : events) {
                    if (event instanceof ClassPrepareEvent ready) install(vm,ready.referenceType(),method,line);
                    if (event instanceof VMDisconnectEvent) return;
                    if (event instanceof BreakpointEvent stopped) {
                        String thread = stopped.thread().name();
                        if (thread.equals("main")) throw new IllegalStateException("Generation ran on the UI thread");
                        System.out.println("PAUSED|" + thread + "|" + stopped.location().lineNumber());
                        new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8)).readLine();
                        events.resume();
                        System.out.println("RELEASED");
                        return;
                    }
                }
                events.resume();
            }
            throw new IllegalStateException("Generation breakpoint was never reached");
        } catch (VMDisconnectedException expected) {
            System.out.println("DISCONNECTED");
        } finally {
            try { vm.dispose(); } catch (VMDisconnectedException ignored) { }
        }
    }
}
