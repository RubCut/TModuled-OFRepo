package dev.moduled.videodate;

import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.jf.dexlib2.Opcode;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.immutable.*;
import org.jf.dexlib2.immutable.instruction.*;
import org.jf.dexlib2.immutable.reference.ImmutableMethodReference;
import org.jf.dexlib2.immutable.reference.ImmutableStringReference;
import org.jf.dexlib2.writer.io.MemoryDataStore;
import org.jf.dexlib2.writer.pool.DexPool;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Synthetic DEX tests: method names are deliberately unrelated to real TikTok names. */
public final class VideoDateTargetDiscoveryTest {
    private static final String DESC = "Lcom/ss/android/ugc/aweme/feed/assem/desc/VideoDescAssem;";
    private static final String ITEM = "Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;";
    private static final String AWEME = "Lcom/ss/android/ugc/aweme/feed/model/Aweme;";
    private static final String FORMAT = "Lfixture/RenamedFormatter;";
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void discoversRenamedMethodsAcrossBaseAndSplits() throws Exception {
        File base = apk("base.apk", "classes.dex", captionDex(false, false));
        File split = apk("split.apk", "classes2.dex", formatterDex(true, false));
        VideoDateTargetDiscovery.Target target = VideoDateTargetDiscovery.discover(List.of(base, split));
        assertEquals("renamedBind", target.bindMethod);
        assertEquals("renamedCaption", target.captionMethod);
        assertEquals("fixture.RenamedFormatter", target.formatterClass);
        assertEquals("renamedDate", target.formatterMethod);
    }

    @Test public void rejectsAmbiguousBindingsCaptionsAndFormatters() throws Exception {
        File format = apk("format.apk", "classes.dex", formatterDex(true, false));
        File caption = apk("caption.apk", "classes.dex", captionDex(false, false));
        File binds = apk("binds.apk", "classes.dex", captionDex(true, false));
        File captions = apk("captions.apk", "classes.dex", captionDex(false, true));
        File formats = apk("formats.apk", "classes.dex", formatterDex(true, true));
        assertThrows(IllegalStateException.class, () -> VideoDateTargetDiscovery.discover(List.of(binds, format)));
        assertThrows(IllegalStateException.class, () -> VideoDateTargetDiscovery.discover(List.of(captions, format)));
        assertThrows(IllegalStateException.class, () -> VideoDateTargetDiscovery.discover(List.of(caption, formats)));
        // Duplicate definitions in different DEX files must not be silently deduplicated.
        assertThrows(IllegalStateException.class, () -> VideoDateTargetDiscovery.discover(List.of(caption, caption, format)));
    }

    @Test public void rejectsPatternOnlyFormattersAndMissingOrAssetOnlyTargets() throws Exception {
        File caption = apk("caption.apk", "classes.dex", captionDex(false, false));
        File patternOnly = apk("pattern.apk", "classes.dex", formatterDex(false, false));
        File asset = apk("asset.apk", "assets/classes.dex", formatterDex(true, false));
        assertThrows(IllegalStateException.class, () -> VideoDateTargetDiscovery.discover(List.of(caption, patternOnly)));
        assertThrows(IllegalStateException.class, () -> VideoDateTargetDiscovery.discover(List.of(caption, asset)));
        assertThrows(IllegalStateException.class, () -> VideoDateTargetDiscovery.discover(List.of(patternOnly)));
    }

    @Test public void malformedDexIsNotAccepted() throws Exception {
        File bad = apk("bad.apk", "classes.dex", new byte[112]);
        assertThrows(IOException.class, () -> VideoDateTargetDiscovery.discover(List.of(bad)));
    }

    private File apk(String name, String entry, byte[] bytes) throws Exception {
        File file = temporary.newFile(name);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(bytes);
            zip.closeEntry();
        }
        return file;
    }

    private byte[] captionDex(boolean extraBind, boolean extraCaption) throws Exception {
        List<ImmutableMethod> methods = new ArrayList<>();
        methods.add(bind("renamedBind"));
        if (extraBind) methods.add(bind("anotherBind"));
        // Same shape but without semantic calls: must not be selected.
        methods.add(method(DESC, "bridge", List.of("Ljava/lang/Object;"), "V", 1,
                List.of(new ImmutableInstruction10x(Opcode.RETURN_VOID))));
        methods.add(caption("renamedCaption"));
        if (extraCaption) methods.add(caption("anotherCaption"));
        return dex(DESC, methods);
    }

    private ImmutableMethod bind(String name) {
        return method(DESC, name, List.of("Ljava/lang/Object;"), "V", 1, List.of(
                call(ITEM, "getAweme", List.of(), AWEME, false),
                call(AWEME, "getDesc", List.of(), "Ljava/lang/String;", false),
                call(AWEME, "getAid", List.of(), "Ljava/lang/String;", false),
                new ImmutableInstruction10x(Opcode.RETURN_VOID)));
    }

    private ImmutableMethod caption(String name) {
        return method(DESC, name, List.of(), "Lcom/bytedance/tux/input/TuxTextView;", 1,
                List.of(new ImmutableInstruction11n(Opcode.CONST_4, 0, 0),
                        new ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)));
    }

    private byte[] formatterDex(boolean semanticCalls, boolean extra) throws Exception {
        List<ImmutableMethod> methods = new ArrayList<>();
        methods.add(formatter("renamedDate", semanticCalls));
        if (extra) methods.add(formatter("anotherDate", semanticCalls));
        return dex(FORMAT, methods);
    }

    private ImmutableMethod formatter(String name, boolean semanticCalls) {
        List<Instruction> body = new ArrayList<>();
        body.add(new ImmutableInstruction21c(Opcode.CONST_STRING, 0, new ImmutableStringReference("M/d/yyyy")));
        if (semanticCalls) {
            body.add(call("Ljava/util/Calendar;", "getInstance", List.of(), "Ljava/util/Calendar;", true));
            body.add(call("Ljava/util/Calendar;", "setTimeInMillis", List.of("J"), "V", false));
            body.add(call("Ljava/text/DateFormat;", "format", List.of("Ljava/util/Date;"), "Ljava/lang/String;", false));
        }
        body.add(new ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0));
        return method(FORMAT, name, List.of("J"), "Ljava/lang/String;", 9, body);
    }

    private ImmutableMethod method(String owner, String name, List<String> parameters,
                                    String result, int access, List<? extends Instruction> body) {
        List<ImmutableMethodParameter> params = new ArrayList<>();
        for (String type : parameters) params.add(new ImmutableMethodParameter(type, null, null));
        return new ImmutableMethod(owner, name, params, result, access, null, null,
                new ImmutableMethodImplementation(4, body, null, null));
    }

    private Instruction call(String owner, String name, List<String> parameters, String result, boolean isStatic) {
        int registers = isStatic ? 0 : 1;
        for (String type : parameters) registers += type.equals("J") || type.equals("D") ? 2 : 1;
        return new ImmutableInstruction3rc(isStatic ? Opcode.INVOKE_STATIC_RANGE : Opcode.INVOKE_VIRTUAL_RANGE,
                0, registers, new ImmutableMethodReference(owner, name, parameters, result));
    }

    private byte[] dex(String owner, List<ImmutableMethod> methods) throws Exception {
        DexPool pool = new DexPool(Opcodes.getDefault());
        pool.internClass(new ImmutableClassDef(owner, 1, "Ljava/lang/Object;", null, null, null, null, methods));
        MemoryDataStore store = new MemoryDataStore();
        pool.writeTo(store);
        return store.getData();
    }
}
