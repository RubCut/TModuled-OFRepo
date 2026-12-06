package dev.moduled.videodate;

import dev.moduled.discovery.DexScanner;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Locates the caption and date-format methods by their DEX behavior, not obfuscated names. */
final class VideoDateTargetDiscovery {
    private static final String DESC = "Lcom/ss/android/ugc/aweme/feed/assem/desc/VideoDescAssem;";
    private static final String ITEM_PARAMS = "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;";
    private static final String AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;";
    private static final String DATE_PATTERN = "M/d/yyyy";

    private VideoDateTargetDiscovery() { }

    static Target discover(Iterable<File> apks) throws IOException {
        List<String> bindTargets = new ArrayList<>();
        List<String> captionTargets = new ArrayList<>();
        List<DexScanner.MethodRef> formatTargets = new ArrayList<>();
        DexScanner.scanApks(apks, null, (method, access) -> method.owner.equals(DESC), code -> {
            DexScanner.MethodRef method = code.method;
            if ((code.access & 0x8) == 0 && method.result.equals("V")
                    && method.parameters.equals(Collections.singletonList("Ljava/lang/Object;"))
                    && callsAwemeGetter(code)
                    && hasCall(code, AWEME, "getDesc", Collections.emptyList(), "Ljava/lang/String;")
                    && hasCall(code, AWEME, "getAid", Collections.emptyList(), "Ljava/lang/String;")) {
                bindTargets.add(method.name);
            }
            if (method.parameters.isEmpty()
                    && (method.result.equals("Lcom/bytedance/tux/input/TuxTextView;")
                        || method.result.equals("Landroid/widget/TextView;"))
                    && (code.access & 0x8) == 0) {
                captionTargets.add(method.name);
            }
        });
        DexScanner.scanApks(apks, DATE_PATTERN, (method, access) ->
                method.result.equals("Ljava/lang/String;")
                        && method.parameters.equals(Collections.singletonList("J"))
                        && (access & 0x8) != 0, code -> {
            if (hasCall(code, "Ljava/util/Calendar;", "getInstance", Collections.emptyList(),
                            "Ljava/util/Calendar;")
                    && hasCall(code, "Ljava/util/Calendar;", "setTimeInMillis", Collections.singletonList("J"), "V")
                    && hasCall(code, "Ljava/text/DateFormat;", "format",
                            Collections.singletonList("Ljava/util/Date;"), "Ljava/lang/String;")) {
                formatTargets.add(code.method);
            }
        });

        if (bindTargets.size() != 1 || captionTargets.size() != 1 || formatTargets.size() != 1) {
            throw new IllegalStateException("TikTok caption/date targets are missing or ambiguous"
                    + " (binds=" + bindTargets.size()
                    + ", captions=" + captionTargets.size()
                    + ", formatters=" + formatTargets.size() + ")");
        }
        DexScanner.MethodRef formatter = formatTargets.get(0);
        return new Target(bindTargets.get(0), captionTargets.get(0),
                DexScanner.className(formatter.owner), formatter.name);
    }

    private static boolean callsAwemeGetter(DexScanner.Code code) {
        for (DexScanner.MethodRef call : code.calls) {
            if (call.owner.equals(ITEM_PARAMS) && call.name.equals("getAweme")
                    && call.parameters.isEmpty() && call.result.equals(AWEME)) return true;
        }
        return false;
    }

    private static boolean hasCall(DexScanner.Code code, String owner, String name,
                                   List<String> parameters, String result) {
        for (DexScanner.MethodRef call : code.calls) {
            if (call.owner.equals(owner) && call.name.equals(name)
                    && call.parameters.equals(parameters) && call.result.equals(result)) return true;
        }
        return false;
    }

    static final class Target {
        final String bindMethod;
        final String captionMethod;
        final String formatterClass;
        final String formatterMethod;

        Target(String bindMethod, String captionMethod, String formatterClass, String formatterMethod) {
            this.bindMethod = bindMethod;
            this.captionMethod = captionMethod;
            this.formatterClass = formatterClass;
            this.formatterMethod = formatterMethod;
        }
    }
}
