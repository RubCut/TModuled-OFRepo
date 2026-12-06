package dev.moduled.videodate;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jf.dexlib2.AccessFlags;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Method;

/** Local static acceptance for real TikTok APKs; does not launch the application. */
public final class VideoDateHostApkVerification {
    private VideoDateHostApkVerification() { }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException("Pass one or more TikTok APK paths");
        for (String path : args) {
            List<File> apks = new ArrayList<>();
            apks.add(new File(path));
            VideoDateTargetDiscovery.Target target = VideoDateTargetDiscovery.discover(apks);
            verifyMethods(new File(path), target);
            System.out.println(path + ": bind=" + target.bindMethod
                    + ", caption=" + target.captionMethod
                    + ", formatter=" + target.formatterClass + "->" + target.formatterMethod);
        }
    }

    private static void verifyMethods(File apk, VideoDateTargetDiscovery.Target target) throws Exception {
        String desc = "Lcom/ss/android/ugc/aweme/feed/assem/desc/VideoDescAssem;";
        String item = "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;";
        String aweme = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;";
        String tux = "Lcom/bytedance/tux/input/TuxTextView;";
        String formatter = "L" + target.formatterClass.replace('.', '/') + ";";
        List<String> needed = Arrays.asList(desc, item, aweme, tux, formatter);
        Map<String, ClassDef> classes = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(apk)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (InputStream input = zip.getInputStream(entry)) {
                    for (ClassDef type : new DexBackedDexFile(Opcodes.getDefault(), input.readAllBytes()).getClasses()) {
                        if (needed.contains(type.getType()) && classes.put(type.getType(), type) != null) {
                            throw new IllegalStateException("Duplicate definition: " + type.getType());
                        }
                    }
                }
            }
        }
        requireMethod(classes.get(desc), target.bindMethod, "V", false, "Ljava/lang/Object;");
        requireMethod(classes.get(desc), target.captionMethod, tux, false);
        requireMethod(classes.get(item), "getAweme", aweme, false);
        requireMethod(classes.get(aweme), "getCreateTime", "J", false);
        requireMethod(classes.get(aweme), "isAd", "Z", false);
        requireMethod(classes.get(formatter), target.formatterMethod, "Ljava/lang/String;", true, "J");
    }

    private static void requireMethod(ClassDef type, String name, String result,
                                      boolean isStatic, String... parameters) {
        if (type != null && AccessFlags.PUBLIC.isSet(type.getAccessFlags())) {
            for (Method method : type.getMethods()) {
                if (method.getName().equals(name) && method.getReturnType().equals(result)
                        && method.getParameterTypes().equals(Arrays.asList(parameters))
                        && AccessFlags.STATIC.isSet(method.getAccessFlags()) == isStatic
                        && AccessFlags.PUBLIC.isSet(method.getAccessFlags())
                        && method.getImplementation() != null) return;
            }
        }
        throw new IllegalStateException("Missing compatible method: " + name);
    }
}
