package dev.moduled.videodate;

import dev.moduled.discovery.DexScanner;
import java.io.File;
import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;

/** Static acceptance on real APKs; does not claim ART or visual verification. */
public final class NativeDateHostApkVerification {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException("Pass TikTok APK paths");
        for (String path : args) {
            File apk = new File(path);
            NativeDateTargetDiscovery.Target target = NativeDateTargetDiscovery.discover(Collections.singletonList(apk));
            if (target.uiCallback == null || target.postTimeView == null) {
                throw new IllegalStateException("Native date UI observer missing or ambiguous: " + path);
            }
            Map<String, Boolean> required = new LinkedHashMap<>();
            required.put("getAweme", false);
            required.put("getCreateTime", false);
            required.put("isAd", false);
            required.put("<init>", false);
            String item = DexScanner.descriptor(NativeDateTargetDiscovery.ITEM);
            String aweme = DexScanner.descriptor(NativeDateTargetDiscovery.AWEME);
            DexScanner.scanApks(Collections.singletonList(apk), null,
                    (method, access) -> (access & 0x9) == 0x1 && method.parameters.isEmpty()
                            && ((method.owner.equals(item) && method.name.equals("getAweme") && method.result.equals(aweme))
                            || (method.owner.equals(item) && method.name.equals("<init>") && method.result.equals("V"))
                            || (method.owner.equals(aweme) && method.name.equals("getCreateTime") && method.result.equals("J"))
                            || (method.owner.equals(aweme) && method.name.equals("isAd") && method.result.equals("Z"))),
                    code -> required.put(code.method.name, true));
            if (required.containsValue(false)) throw new IllegalStateException("Missing host model API: " + required);
            if (!target.renderer.parameters.get(0).equals(target.renderer.result)) {
                throw new IllegalStateException("Renderer input/output state types differ");
            }
            verifyStartupContract(apk, target);
            verifyEventField(apk, item);
            System.out.println("PASS " + path + ": native renderer=" + target.renderer.owner + "->"
                    + target.renderer.name + "; state=" + target.stateOwner + "; postTimeText="
                    + target.stateFields.get(4).name + "; UI=" + target.uiCallback.owner + "->"
                    + target.uiCallback.name + "; view=" + target.postTimeView.name + "; startup contract=PASS");
        }
    }

    private static void verifyStartupContract(File apk, NativeDateTargetDiscovery.Target target) throws Exception {
        List<DexScanner.MethodRef> candidates = new ArrayList<>();
        List<DexScanner.Code> stateStrings = new ArrayList<>();
        DexScanner.scanApks(Collections.singletonList(apk), null,
                (method, access) -> (method.owner.equals(target.renderer.owner)
                        && method.name.equals("paramSync2StateAccept") && (access & (0x8 | 0x40 | 0x1000)) == 0
                        && method.parameters.size() == 2
                        && method.parameters.get(1).equals(DexScanner.descriptor(NativeDateTargetDiscovery.ITEM))
                        && method.parameters.get(0).equals(method.result)
                        && !method.result.equals("Ljava/lang/Object;"))
                        || (method.owner.equals(target.stateOwner) && method.name.equals("toString")),
                code -> {
                    if (code.method.owner.equals(target.renderer.owner)) candidates.add(code.method);
                    else stateStrings.add(code);
                });
        if (candidates.size() != 1 || !candidates.get(0).name.equals(target.renderer.name)
                || !candidates.get(0).parameters.equals(target.renderer.parameters)
                || stateStrings.size() != 1 || !stateStrings.get(0).strings.containsAll(List.of(
                        "VideoAuthorInfoState(titleViewText=", ", titleViewVisible=", ", titleViewTabletFollowVisible=",
                        ", titleVerifyInfo=", ", postTimeText="))) {
            throw new IllegalStateException("Startup reflection contract differs from native DEX discovery");
        }
    }

    private static void verifyEventField(File apk, String item) throws Exception {
        int found = 0;
        try (ZipFile zip = new ZipFile(apk)) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (java.io.InputStream input = zip.getInputStream(entry)) {
                    for (ClassDef type : new DexBackedDexFile(Opcodes.getDefault(), input.readAllBytes()).getClasses()) {
                        if (!type.getType().equals(item)) continue;
                        for (Field field : type.getFields()) {
                            if ((field.getAccessFlags() & 0x18) == 0x10) {
                                throw new IllegalStateException("Final instance video item field: " + field.getName());
                            }
                            if (field.getName().equals("mEventType")
                                    && field.getType().equals("Ljava/lang/String;")
                                    && (field.getAccessFlags() & 0x9) == 0x1) found++;
                        }
                    }
                }
            }
        }
        if (found != 1) throw new IllegalStateException("Expected one public instance mEventType field, got " + found);
    }
}
