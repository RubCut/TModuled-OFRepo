package dev.moduled.hashtags;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jf.dexlib2.AccessFlags;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.MethodReference;
import org.jf.dexlib2.iface.reference.Reference;
import org.jf.dexlib2.iface.reference.StringReference;

/** Read-only validation of actual flag call sites, not just the presence of a string. */
public final class HostApkVerification {
    public static void main(String[] args) throws Exception {
        Map<String, ClassDef> readers = new LinkedHashMap<>();
        List<Method> gates = new ArrayList<>();
        ClassDef[] settings = new ClassDef[1];
        int[] dexCount = {0};
        visit(args[0], (entry, bytes, classes) -> {
            dexCount[0]++;
            Set<String> names = DexReaderDiscovery.findInDex(bytes);
            for (ClassDef type : classes) {
                String name = className(type.getType());
                if (names.contains(name) && compatibleReader(type)) {
                    require(readers.put(name, type) == null, "Duplicate experiment reader definition");
                }
                if (name.equals(UnlimitedHashtagsModule.SETTINGS)) {
                    require(settings[0] == null, "Duplicate SettingsManager definition");
                    settings[0] = type;
                }
                for (Method method : type.getMethods()) {
                    if (method.getReturnType().equals("Z") && method.getParameterTypes().isEmpty()
                            && method.getImplementation() != null && containsFlag(method)) {
                        gates.add(method);
                        System.out.println(entry + ": hashtag limit switch " + method);
                    }
                }
            }
        });
        require(readers.size() == 1, "Expected one structurally compatible experiment reader: " + readers.keySet());
        require(gates.size() == 1, "Expected one boolean hashtag limit switch, found " + gates.size());
        require(settings[0] != null, "SettingsManager missing");
        require(booleanReaderCount(settings[0], true) >= 1, "Static boolean settings entrypoint missing");
        ClassDef reader = readers.values().iterator().next();
        require(booleanReaderCount(reader, false) >= 1, "Boolean experiment entrypoint missing");
        Method gate = gates.get(0);
        boolean callsHookedReader = false;
        for (Instruction instruction : gate.getImplementation().getInstructions()) {
            if (!(instruction instanceof ReferenceInstruction)) continue;
            Reference reference = ((ReferenceInstruction) instruction).getReference();
            if (!(reference instanceof MethodReference)) continue;
            MethodReference method = (MethodReference) reference;
            if (method.getDefiningClass().equals(reader.getType()) && method.getReturnType().equals("Z")
                    && method.getParameterTypes().equals(Arrays.asList("I", "Ljava/lang/String;", "Z", "Z"))) {
                callsHookedReader = true;
            }
        }
        require(callsHookedReader, "Hashtag switch no longer calls the hooked boolean reader");
        Set<String> consumers = new LinkedHashSet<>();
        visit(args[0], (entry, bytes, classes) -> {
            for (ClassDef type : classes) {
                for (Method method : type.getMethods()) {
                    if (method.getImplementation() == null) continue;
                    for (Instruction instruction : method.getImplementation().getInstructions()) {
                        if (instruction instanceof ReferenceInstruction
                                && ((ReferenceInstruction) instruction).getReference().toString().equals(gate.toString())) {
                            consumers.add(method.toString());
                        }
                    }
                }
            }
        });
        require(consumers.size() >= 2, "Expected caption/publish consumers of the hashtag switch");
        System.out.println("Experiment reader: " + reader.getType());
        System.out.println("Planned boolean hooks: " + (booleanReaderCount(reader, false) + booleanReaderCount(settings[0], true)));
        for (String consumer : consumers) System.out.println("Switch consumer: " + consumer);
        System.out.println("PASS: " + dexCount[0] + " DEX; exact flag, boolean reader structure and "
                + consumers.size() + " switch consumers verified.");
        System.out.println("Static APK inspection only. Entering >5 hashtags and publishing require device verification.");
    }

    private static boolean containsFlag(Method method) {
        for (Instruction instruction : method.getImplementation().getInstructions()) {
            if (!(instruction instanceof ReferenceInstruction)) continue;
            Reference reference = ((ReferenceInstruction) instruction).getReference();
            if (reference instanceof StringReference
                    && ((StringReference) reference).getString().equals(UnlimitedHashtagsModule.FLAG)) return true;
        }
        return false;
    }

    private static int booleanReaderCount(ClassDef type, boolean isStatic) {
        int count = 0;
        for (Method method : type.getMethods()) {
            if (!method.getReturnType().equals("Z") || method.getImplementation() == null
                    || AccessFlags.STATIC.isSet(method.getAccessFlags()) != isStatic) continue;
            List<? extends CharSequence> parameters = method.getParameterTypes();
            if (parameters.equals(Arrays.asList("Ljava/lang/String;", "Z"))
                    || (!isStatic && (parameters.equals(Arrays.asList("I", "Ljava/lang/String;", "Z", "Z"))
                    || parameters.equals(Arrays.asList("I", "I", "Ljava/lang/String;", "Z", "Z"))))) count++;
        }
        return count;
    }

    private static boolean compatibleReader(ClassDef type) {
        Set<String> shapes = new LinkedHashSet<>();
        boolean singleton = false;
        for (Method method : type.getMethods()) {
            if (method.getImplementation() == null) continue;
            if (AccessFlags.STATIC.isSet(method.getAccessFlags())) {
                singleton |= method.getParameterTypes().isEmpty() && method.getReturnType().equals(type.getType());
            } else {
                StringBuilder signature = new StringBuilder("(");
                for (CharSequence parameter : method.getParameterTypes()) signature.append(parameter);
                shapes.add(signature.append(')').append(method.getReturnType()).toString());
            }
        }
        return singleton && shapes.containsAll(Set.of("(IILjava/lang/String;Z)I", "(ILjava/lang/String;ZZ)Z",
                "(IJLjava/lang/String;Z)J", "(ILjava/lang/String;ZF)F", "(DILjava/lang/String;Z)D",
                "(IIILjava/lang/String;Z)I", "(ILjava/lang/String;)I"));
    }

    private static void visit(String apk, Visitor visitor) throws Exception {
        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (InputStream input = zip.getInputStream(entry)) {
                    byte[] bytes = input.readAllBytes();
                    visitor.visit(entry.getName(), bytes, new DexBackedDexFile(Opcodes.getDefault(), bytes).getClasses());
                }
            }
        }
    }
    private interface Visitor {
        void visit(String entry, byte[] bytes, Iterable<? extends ClassDef> classes) throws Exception;
    }
    private static String className(String descriptor) {
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
