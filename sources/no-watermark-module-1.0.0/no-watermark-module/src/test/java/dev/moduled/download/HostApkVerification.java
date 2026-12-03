package dev.moduled.download;

import java.io.File;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jf.dexlib2.AccessFlags;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;

/** Static checks only: no execution, installation or alteration of the input APK. */
public final class HostApkVerification {
    public static void main(String[] args) throws Exception {
        String video = descriptor(DownloadAdapter.VIDEO);
        String url = descriptor(DownloadAdapter.URL);
        String aweme = descriptor(DownloadAdapter.AWEME);
        String selector = descriptor(DownloadAdapter.SELECTOR);
        String playback = descriptor("com.ss.android.ugc.aweme.feed.model.VideoUrlModel");
        String config = "LX/18Mb;";
        String protocol = descriptor("com.ss.android.ugc.trill.download.protocol.download.AwemeVideoDownloadAbilityProtocol");
        Set<String> targets = Set.of(video, url, aweme, selector, playback, config, protocol);
        Map<String, ClassDef> found = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(new File(args[0]))) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (InputStream in = zip.getInputStream(entry)) {
                    for (ClassDef type : new DexBackedDexFile(Opcodes.getDefault(), in.readAllBytes()).getClasses()) {
                        if (!targets.contains(type.getType())) continue;
                        require(found.put(type.getType(), type) == null, "Duplicate target " + type.getType());
                        System.out.println(entry.getName() + ": " + type.getType());
                    }
                }
            }
        }
        require(found.keySet().equals(targets), "Missing download adapter classes");
        Method getter = method(found.get(video), "getDownloadAddr", url);
        method(found.get(video), "getDownloadNoWatermarkAddr", url);
        method(found.get(video), "getPlayAddr", playback);
        require(url.equals(found.get(playback).getSuperclass()), "Playback URL must extend UrlModel");
        method(found.get(url), "getUrlList", "Ljava/util/List;");
        method(found.get(aweme), "getVideo", video);
        require(references(getter, video + "->downloadAddr:" + url), "Getter no longer reads downloadAddr");
        field(found.get(selector), "LIZ", url);
        field(found.get(selector), "LIZIZ", "Ljava/lang/String;");
        field(found.get(selector), "LIZJ", "Z");
        field(found.get(selector), "LIZLLL", "Z");
        field(found.get(selector), "LJ", "Ljava/lang/String;");
        Method normal = method(found.get(selector), "LIZIZ", "V", aweme);
        Method local = method(found.get(selector), "LIZ", "V", aweme, "Z");
        require(references(normal, video + "->getDownloadAddr()" + url), "Native selector does not call download getter");
        require(references(local, video + "->getDownloadNoWatermarkAddr()" + url), "Local watermark path changed");
        for (Method selection : List.of(normal, local)) {
            require(references(selection, selector + "->LIZ:" + url), "Selector output field changed");
            require(references(selection, selector + "->LIZIZ:Ljava/lang/String;"), "Selector cache field changed");
            require(references(selection, selector + "->LIZJ:Z"), "Selector local watermark flag changed");
        }
        boolean constructorPath = false;
        for (Method constructor : found.get(config).getMethods()) {
            if (!constructor.getName().equals("<init>")) continue;
            constructorPath |= references(constructor, selector + "->LIZIZ(" + aweme + ")V")
                    && references(constructor, selector + "->LIZ(" + aweme + "Z)V")
                    && references(constructor, selector + "->LIZJ:Z")
                    && references(constructor, config + "->LJIJ:Z")
                    && references(constructor, selector + "->LIZIZ:Ljava/lang/String;");
        }
        require(constructorPath, "Native config no longer consumes the selected cache and local watermark flag");
        method(found.get(protocol), "LJFF", "Ljava/util/List;");
        System.out.println("PASS: model URLs, playback inheritance, native selectors, cache and local watermark flag flow.");
        System.out.println("Adapter is pinned to TikTok 48.0.4 / 2024800040. Static APK inspection only.");
        System.out.println("ART interception, CDN downloads and saved gallery files require device verification.");
    }

    private static Method method(ClassDef type, String name, String result, String... args) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getReturnType().equals(result)
                    && method.getParameterTypes().equals(Arrays.asList(args))
                    && AccessFlags.PUBLIC.isSet(method.getAccessFlags())
                    && !AccessFlags.STATIC.isSet(method.getAccessFlags())
                    && !AccessFlags.ABSTRACT.isSet(method.getAccessFlags())) return method;
        }
        throw new IllegalStateException("Missing method " + type.getType() + "->" + name);
    }

    private static void field(ClassDef type, String name, String expected) {
        for (Field field : type.getFields()) {
            if (field.getName().equals(name) && field.getType().equals(expected)
                    && AccessFlags.PUBLIC.isSet(field.getAccessFlags())
                    && !AccessFlags.STATIC.isSet(field.getAccessFlags())
                    && !AccessFlags.FINAL.isSet(field.getAccessFlags())) return;
        }
        throw new IllegalStateException("Missing mutable field " + type.getType() + "->" + name);
    }

    private static boolean references(Method method, String expected) {
        if (method.getImplementation() == null) return false;
        for (Instruction instruction : method.getImplementation().getInstructions()) {
            if (instruction instanceof ReferenceInstruction
                    && ((ReferenceInstruction) instruction).getReference().toString().equals(expected)) return true;
        }
        return false;
    }

    private static String descriptor(String name) { return "L" + name.replace('.', '/') + ";"; }
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
