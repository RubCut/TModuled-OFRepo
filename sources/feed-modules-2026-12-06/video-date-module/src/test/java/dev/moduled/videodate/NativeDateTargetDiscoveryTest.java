package dev.moduled.videodate;

import static org.junit.Assert.*;

import dev.moduled.discovery.DexScanner;
import java.io.File;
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
import org.jf.dexlib2.immutable.reference.*;
import org.jf.dexlib2.writer.io.MemoryDataStore;
import org.jf.dexlib2.writer.pool.DexPool;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class NativeDateTargetDiscoveryTest {
    private static final String VM = DexScanner.descriptor(NativeDateTargetDiscovery.AUTHOR_VM);
    private static final String ITEM = DexScanner.descriptor(NativeDateTargetDiscovery.ITEM);
    private static final String AWEME = DexScanner.descriptor(NativeDateTargetDiscovery.AWEME);
    private static final String GATE = "Lfixture/RenamedGate;";
    private static final String STATE = "Lfixture/State;";
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void findsRenamedNativeRendererAndOnlyItsReferencedPredicateAcrossSplits() throws Exception {
        File base = apk("base", VM, List.of(renderer("renamedSync")));
        File split = apk("split", GATE, List.of(predicate("renamedGate", "homepage_hot"),
                predicate("searchGate", "general_search")));
        NativeDateTargetDiscovery.Target target = NativeDateTargetDiscovery.discover(List.of(base, split));
        assertEquals("renamedSync", target.renderer.name);
        assertEquals("renamedGate", target.predicate.name);
        assertEquals(STATE, target.stateOwner);
        assertEquals("field4", target.stateFields.get(4).name);
    }

    @Test public void rejectsUnreferencedNearMatchesMissingAndAmbiguousRenderers() throws Exception {
        File base = apk("base", VM, List.of(renderer("one")));
        File gate = apk("gate", GATE, List.of(predicate("renamedGate", "homepage_hot")));
        File wrong = apk("wrong", GATE, List.of(predicate("otherMethod", "homepage_hot")));
        File ambiguous = apk("ambiguous", VM, List.of(renderer("one"), renderer("two")));
        assertThrows(IllegalStateException.class, () -> NativeDateTargetDiscovery.discover(List.of(base, wrong)));
        assertThrows(IllegalStateException.class, () -> NativeDateTargetDiscovery.discover(List.of(ambiguous, gate)));
        assertThrows(IllegalStateException.class, () -> NativeDateTargetDiscovery.discover(List.of(gate)));
        assertThrows(IllegalStateException.class, () -> NativeDateTargetDiscovery.discover(List.of(base, gate, gate)));
    }

    @Test public void methodsWithAdditionalEffectsCannotMasqueradeAsSimpleEventPredicate() throws Exception {
        File base = apk("base", VM, List.of(renderer("sync")));
        List<Instruction> code = predicateBody("homepage_hot");
        code.add(0, call("Lfixture/Analytics;", "track", List.of(), "V"));
        File gate = apk("gate", GATE, List.of(method(GATE, "renamedGate", List.of("Ljava/lang/String;"), "Z", 9, code)));
        assertThrows(IllegalStateException.class, () -> NativeDateTargetDiscovery.discover(List.of(base, gate)));
    }

    private ImmutableMethod renderer(String name) {
        return method(VM, name, List.of("Lfixture/State;", ITEM), "Lfixture/State;", 1, List.of(
                new ImmutableInstruction21c(Opcode.CONST_STRING, 0, new ImmutableStringReference("show_play_count")),
                new ImmutableInstruction22c(Opcode.IGET_OBJECT, 0, 1,
                        new ImmutableFieldReference(ITEM, "mEventType", "Ljava/lang/String;")),
                call(ITEM, "getAweme", List.of(), AWEME),
                call(AWEME, "getCreateTime", List.of(), "J"),
                call("Landroid/text/TextUtils;", "isEmpty", List.of("Ljava/lang/CharSequence;"), "Z"),
                call(GATE, "renamedGate", List.of("Ljava/lang/String;"), "Z"),
                new ImmutableInstruction3rc(Opcode.INVOKE_DIRECT_RANGE, 0, 6,
                        new ImmutableMethodReference(STATE, "<init>", NativeDateTargetDiscovery.STATE_PARAMETERS, "V")),
                new ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0)));
    }

    private ImmutableMethod predicate(String name, String event) {
        return method(GATE, name, List.of("Ljava/lang/String;"), "Z", 9, predicateBody(event));
    }

    private List<Instruction> predicateBody(String event) {
        return new ArrayList<>(List.of(
                new ImmutableInstruction21c(Opcode.CONST_STRING, 0, new ImmutableStringReference(event)),
                call("Landroid/text/TextUtils;", "equals",
                        List.of("Ljava/lang/CharSequence;", "Ljava/lang/CharSequence;"), "Z"),
                new ImmutableInstruction11x(Opcode.RETURN, 0)));
    }

    private Instruction call(String owner, String name, List<String> args, String result) {
        return new ImmutableInstruction3rc(Opcode.INVOKE_STATIC_RANGE, 0, args.size(),
                new ImmutableMethodReference(owner, name, args, result));
    }

    private ImmutableMethod method(String owner, String name, List<String> args, String result,
                                    int flags, List<? extends Instruction> code) {
        List<ImmutableMethodParameter> params = new ArrayList<>();
        for (String type : args) params.add(new ImmutableMethodParameter(type, null, null));
        return new ImmutableMethod(owner, name, params, result, flags, null, null,
                new ImmutableMethodImplementation(8, code, null, null));
    }

    private File apk(String name, String owner, List<ImmutableMethod> methods) throws Exception {
        DexPool pool = new DexPool(Opcodes.getDefault());
        pool.internClass(new ImmutableClassDef(owner, 1, "Ljava/lang/Object;", null, null, null, null, methods));
        if (owner.equals(VM)) {
            List<ImmutableField> fields = new ArrayList<>();
            List<Instruction> read = new ArrayList<>(), write = new ArrayList<>();
            read.add(new ImmutableInstruction21c(Opcode.CONST_STRING, 0,
                    new ImmutableStringReference("VideoAuthorInfoState(titleViewText=")));
            read.add(new ImmutableInstruction21c(Opcode.CONST_STRING, 0,
                    new ImmutableStringReference(", postTimeText=")));
            for (int i = 0; i < 5; i++) {
                String type = NativeDateTargetDiscovery.STATE_PARAMETERS.get(i);
                fields.add(new ImmutableField(STATE, "field" + i, type, 17, null, null, null));
                ImmutableFieldReference ref = new ImmutableFieldReference(STATE, "field" + i, type);
                read.add(new ImmutableInstruction22c(type.equals("I") ? Opcode.IGET : Opcode.IGET_OBJECT, 0, 1, ref));
                write.add(new ImmutableInstruction22c(type.equals("I") ? Opcode.IPUT : Opcode.IPUT_OBJECT, i + 1, 0, ref));
            }
            read.add(new ImmutableInstruction11x(Opcode.RETURN_OBJECT, 0));
            write.add(new ImmutableInstruction10x(Opcode.RETURN_VOID));
            pool.internClass(new ImmutableClassDef(STATE, 1, "Ljava/lang/Object;", null, null, null, fields, List.of(
                    method(STATE, "toString", List.of(), "Ljava/lang/String;", 17, read),
                    method(STATE, "<init>", NativeDateTargetDiscovery.STATE_PARAMETERS, "V", 65537, write))));
        }
        MemoryDataStore bytes = new MemoryDataStore(); pool.writeTo(bytes);
        File file = temp.newFile(name + ".apk");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            zip.putNextEntry(new ZipEntry("classes.dex")); zip.write(bytes.getData()); zip.closeEntry();
        }
        return file;
    }
}
