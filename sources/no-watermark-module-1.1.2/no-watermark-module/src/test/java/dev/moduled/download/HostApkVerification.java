package dev.moduled.download;

import dev.moduled.discovery.DexScanner;
import java.io.File;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jf.dexlib2.AccessFlags;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.FieldReference;

/** Exercises production discovery, then independently checks the actual DEX using dexlib2. */
public final class HostApkVerification {
    public static void main(String[] args) throws Exception {
        String video = DexScanner.descriptor(DownloadAdapter.VIDEO);
        String url = DexScanner.descriptor(DownloadAdapter.URL);
        String aweme = DexScanner.descriptor(DownloadAdapter.AWEME);
        List<DownloadTargetDiscovery.Spec> specs = DownloadTargetDiscovery.findInApks(List.of(new File(args[0])), video, url, aweme);
        require(!specs.isEmpty(), "No semantically verified download selectors; getter-only coverage");
        Map<String, ClassDef> found = new LinkedHashMap<>();
        Set<String> outputReads = new LinkedHashSet<>();
        try (ZipFile zip = new ZipFile(args[0])) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (InputStream input = zip.getInputStream(entry)) {
                    for (ClassDef type : new DexBackedDexFile(Opcodes.getDefault(), input.readAllBytes()).getClasses()) {
                        if (type.getType().equals(video) || type.getType().equals(url) || type.getType().equals(aweme)
                                || specs.stream().anyMatch(spec -> type.getType().equals(DexScanner.descriptor(spec.owner)))) {
                            require(found.put(type.getType(), type) == null, "Duplicate model or selector definition");
                        }
                        for (Method method : type.getMethods()) {
                            if (method.getImplementation() == null) continue;
                            for (Instruction instruction : method.getImplementation().getInstructions()) {
                                if (!(instruction instanceof ReferenceInstruction)
                                        || !instruction.getOpcode().name().startsWith("IGET")) continue;
                                Object ref = ((ReferenceInstruction) instruction).getReference();
                                if (!(ref instanceof FieldReference)) continue;
                                FieldReference field = (FieldReference) ref;
                                for (DownloadTargetDiscovery.Spec spec : specs) {
                                    if (field.getDefiningClass().equals(DexScanner.descriptor(spec.owner))
                                            && !type.getType().equals(field.getDefiningClass())) outputReads.add(field.toString());
                                }
                            }
                        }
                    }
                }
            }
        }
        require(found.containsKey(video) && found.containsKey(url) && found.containsKey(aweme), "Missing stable models");
        method(found.get(video), "getDownloadAddr");
        method(found.get(url), "getUrlList");
        method(found.get(aweme), "getVideo");
        for (DownloadTargetDiscovery.Spec spec : specs) {
            ClassDef type = found.get(DexScanner.descriptor(spec.owner));
            require(type != null, "Discovered selector is undefined");
            field(type, spec.address, url); field(type, spec.cache, "Ljava/lang/String;");
            field(type, spec.watermark, "Z"); field(type, spec.scene, "Ljava/lang/String;");
            for (String output : List.of(spec.address + ":" + url, spec.cache + ":Ljava/lang/String;", spec.watermark + ":Z")) {
                require(outputReads.contains(type.getType() + "->" + output), "Selector output has no external consumer: " + output);
            }
            for (Map.Entry<String, Boolean> selection : spec.methods.entrySet()) {
                String name = selection.getKey();
                if (selection.getValue()) name = name.substring(0, name.length() - 2);
                Method method = method(type, name, selection.getValue() ? new String[]{aweme, "Z"} : new String[]{aweme});
                require(method.getReturnType().equals("V"), "Selector must return void");
                require(references(method, type.getType() + "->" + spec.address + ":" + url), "Missing output address reference");
                require(references(method, type.getType() + "->" + spec.cache + ":Ljava/lang/String;"), "Missing cache reference");
            }
            System.out.println("Selector: " + spec.owner + "; methods=" + spec.methods.keySet()
                    + "; address=" + spec.address + "; cache=" + spec.cache + "; localWatermark=" + spec.watermark + "; scene=" + spec.scene);
        }
        System.out.println("PASS: stable model API, discovered selectors and external URL/cache/watermark consumers; "
                + "no version or obfuscated name pin.");
        System.out.println("Static APK inspection only; ART interception and saved gallery files still require device verification.");
    }

    private static Method method(ClassDef type, String name, String... parameters) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterTypes().equals(Arrays.asList(parameters))
                    && !AccessFlags.STATIC.isSet(method.getAccessFlags()) && method.getImplementation() != null) return method;
        }
        throw new IllegalStateException("Missing method " + name);
    }
    private static void field(ClassDef type, String name, String expected) {
        for (org.jf.dexlib2.iface.Field field : type.getFields()) {
            if (field.getName().equals(name) && field.getType().equals(expected)
                    && !AccessFlags.STATIC.isSet(field.getAccessFlags()) && !AccessFlags.FINAL.isSet(field.getAccessFlags())) return;
        }
        throw new IllegalStateException("Missing mutable field " + name);
    }
    private static boolean references(Method method, String expected) {
        for (Instruction instruction : method.getImplementation().getInstructions()) {
            if (instruction instanceof ReferenceInstruction
                    && ((ReferenceInstruction) instruction).getReference().toString().equals(expected)) return true;
        }
        return false;
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
