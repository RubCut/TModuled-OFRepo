package dev.moduled.videodate;

import dev.moduled.discovery.DexScanner;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Finds the native author/date renderer and the recommendation check it uses. */
final class NativeDateTargetDiscovery {
    static final String AUTHOR_VM =
            "com.ss.android.ugc.aweme.feed.assem.videoauthorinfo.VideoAuthorInfoVM";
    static final String AUTHOR_UI =
            "com.ss.android.ugc.aweme.feed.assem.videoauthorinfo.VideoAuthorInfoRelationAssem";
    static final String ITEM = "com.ss.android.ugc.aweme.feed.model.VideoItemParams";
    static final String AWEME = "com.ss.android.ugc.aweme.feed.model.Aweme";
    static final String RECOMMENDATIONS = "homepage_hot";
    private static final String STRING = "Ljava/lang/String;";
    private static final String TEXT_UTILS = "Landroid/text/TextUtils;";
    static final List<String> STATE_PARAMETERS = Collections.unmodifiableList(Arrays.asList(
            STRING, "I", "I", "Lkotlin/Pair;", STRING));

    private NativeDateTargetDiscovery() { }

    static Target discover(Iterable<File> apks) throws IOException {
        List<DexScanner.Code> renderers = new ArrayList<>();
        List<DexScanner.Code> predicates = new ArrayList<>();
        Set<String> uiConstructors = new LinkedHashSet<>();
        // One APK pass, on the module's discovery thread. Names of obfuscated helpers
        // are never used as compatibility evidence.
        DexScanner.scanApks(apks, null, (method, access) ->
                method.owner.equals(DexScanner.descriptor(AUTHOR_VM))
                        || method.owner.equals(DexScanner.descriptor(AUTHOR_UI))
                        || ((access & 0x8) != 0 && method.result.equals("Z")
                        && method.parameters.equals(Collections.singletonList(STRING))), code -> {
            if (code.method.owner.equals(DexScanner.descriptor(AUTHOR_VM))) {
                List<String> parameters = code.method.parameters;
                if ((code.access & 0x8) == 0 && parameters.size() == 2
                        && parameters.get(1).equals(DexScanner.descriptor(ITEM))
                        && code.method.result.startsWith("L")
                        && code.strings.contains("show_play_count")
                        && code.calls(DexScanner.descriptor(ITEM), "getAweme")
                        && code.calls(DexScanner.descriptor(AWEME), "getCreateTime")
                        && code.calls(TEXT_UTILS, "isEmpty")) {
                    renderers.add(code);
                }
            } else if (code.method.owner.equals(DexScanner.descriptor(AUTHOR_UI))) {
                for (DexScanner.MethodRef call : code.calls) {
                    if (call.name.equals("<init>")) uiConstructors.add(call.owner);
                }
            } else if (code.strings.size() == 1 && code.strings.contains(RECOMMENDATIONS)
                    && code.reads.isEmpty() && code.writes.isEmpty() && code.calls.size() == 1) {
                DexScanner.MethodRef call = code.calls.get(0);
                if (call.is(TEXT_UTILS, "equals") && call.result.equals("Z")
                        && call.parameters.equals(java.util.Arrays.asList(
                        "Ljava/lang/CharSequence;", "Ljava/lang/CharSequence;"))) {
                    predicates.add(code);
                }
            }
        });
        if (renderers.size() != 1) {
            throw new IllegalStateException("Native TikTok date renderer missing or ambiguous: "
                    + renderers.size());
        }
        DexScanner.Code renderer = renderers.get(0);
        List<DexScanner.MethodRef> gates = new ArrayList<>();
        for (DexScanner.Code predicate : predicates) {
            for (DexScanner.MethodRef call : renderer.calls) {
                if (sameMethod(call, predicate.method)) {
                    gates.add(predicate.method);
                    break;
                }
            }
        }
        boolean eventField = renderer.reads.stream().anyMatch(field ->
                field.owner.equals(DexScanner.descriptor(ITEM))
                        && field.name.equals("mEventType") && field.type.equals(STRING));
        if (gates.size() != 1 || !eventField) {
            throw new IllegalStateException("Native TikTok recommendation date gate missing or ambiguous: "
                    + gates.size() + "; eventField=" + eventField);
        }
        Set<String> stateOwners = new LinkedHashSet<>();
        for (DexScanner.MethodRef call : renderer.calls) {
            if (call.name.equals("<init>") && call.parameters.equals(STATE_PARAMETERS)) {
                stateOwners.add(call.owner);
            }
        }
        if (stateOwners.size() != 1) {
            throw new IllegalStateException("Native author state constructor missing or ambiguous: " + stateOwners.size());
        }
        String stateOwner = stateOwners.iterator().next();
        List<DexScanner.Code> states = new ArrayList<>();
        List<DexScanner.Code> constructors = new ArrayList<>();
        List<DexScanner.Code> uiCallbacks = new ArrayList<>();
        DexScanner.scanApks(apks, null, (method, access) -> (method.owner.equals(stateOwner)
                && ((method.name.equals("toString") && method.parameters.isEmpty() && method.result.equals(STRING))
                || (method.name.equals("<init>") && method.parameters.equals(STATE_PARAMETERS))))
                || (uiConstructors.contains(method.owner) && (access & 8) == 0
                && method.parameters.equals(Arrays.asList("Ljava/lang/Object;", "Ljava/lang/Object;"))
                && method.result.equals("Ljava/lang/Object;")), code -> {
            if (code.method.owner.equals(stateOwner)) {
                if (code.method.name.equals("<init>")) constructors.add(code);
                else if (code.strings.contains("VideoAuthorInfoState(titleViewText=")
                        && code.strings.contains(", postTimeText=")) states.add(code);
            } else if (code.strings.isEmpty() && code.writes.isEmpty() && !code.reads.isEmpty()
                    && code.calls("Landroid/widget/TextView;", "setText")
                    && code.calls("Landroid/widget/TextView;", "setShadowLayer")
                    && code.calls("Lcom/bytedance/tux/input/TuxTextView;", "setTuxFont")) {
                DexScanner.FieldRef first = code.reads.iterator().next();
                if (first.owner.equals(DexScanner.descriptor(AUTHOR_UI))
                        && first.type.equals("Lcom/bytedance/tux/input/TuxTextView;")) uiCallbacks.add(code);
            }
        });
        if (states.size() != 1 || constructors.size() != 1) {
            throw new IllegalStateException("Native author state layout missing or ambiguous");
        }
        List<DexScanner.FieldRef> fields = new ArrayList<>(states.get(0).reads);
        if (fields.size() != STATE_PARAMETERS.size()
                || !fields.equals(new ArrayList<>(constructors.get(0).writes))) {
            throw new IllegalStateException("Native author state constructor/layout mismatch");
        }
        for (int i = 0; i < fields.size(); i++) {
            if (!fields.get(i).owner.equals(stateOwner) || !fields.get(i).type.equals(STATE_PARAMETERS.get(i))) {
                throw new IllegalStateException("Incompatible native author state field");
            }
        }
        DexScanner.Code ui = uiCallbacks.size() == 1 ? uiCallbacks.get(0) : null;
        return new Target(renderer.method, gates.get(0), stateOwner, fields,
                ui == null ? null : ui.method, ui == null ? null : ui.reads.iterator().next());
    }

    private static boolean sameMethod(DexScanner.MethodRef first, DexScanner.MethodRef second) {
        return first.is(second.owner, second.name) && first.result.equals(second.result)
                && first.parameters.equals(second.parameters);
    }

    static final class Target {
        final DexScanner.MethodRef renderer;
        final DexScanner.MethodRef predicate;
        final String stateOwner;
        final List<DexScanner.FieldRef> stateFields;
        final DexScanner.MethodRef uiCallback;
        final DexScanner.FieldRef postTimeView;

        Target(DexScanner.MethodRef renderer, DexScanner.MethodRef predicate,
               String stateOwner, List<DexScanner.FieldRef> stateFields,
               DexScanner.MethodRef uiCallback, DexScanner.FieldRef postTimeView) {
            this.renderer = renderer;
            this.predicate = predicate;
            this.stateOwner = stateOwner;
            this.stateFields = Collections.unmodifiableList(new ArrayList<>(stateFields));
            this.uiCallback = uiCallback;
            this.postTimeView = postTimeView;
        }
    }
}
