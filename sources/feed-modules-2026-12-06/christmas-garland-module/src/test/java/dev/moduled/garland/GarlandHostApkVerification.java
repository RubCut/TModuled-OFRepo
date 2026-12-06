package dev.moduled.garland;

import dev.moduled.patcher.xml.BinaryXmlReader;
import dev.moduled.patcher.xml.XmlElement;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.jf.dexlib2.Opcodes;
import org.jf.dexlib2.dexbacked.DexBackedDexFile;
import org.jf.dexlib2.iface.ClassDef;
import org.jf.dexlib2.iface.Field;
import org.jf.dexlib2.iface.Method;
import org.jf.dexlib2.iface.instruction.Instruction;
import org.jf.dexlib2.iface.instruction.NarrowLiteralInstruction;
import org.jf.dexlib2.iface.instruction.ReferenceInstruction;
import org.jf.dexlib2.iface.reference.FieldReference;
import org.jf.dexlib2.iface.reference.MethodReference;

/** Verifies real DEX definitions and call paths, without claiming an ART/device run. */
public final class GarlandHostApkVerification {
    private static final String VIEW = "Landroid/view/View;", GROUP = "Landroid/view/ViewGroup;";
    private static final String PLAYER = "com.ss.android.ugc.aweme.feed.adapter.playerview.FeedVideoPlayerView";
    private static final String EMPTY = "com.ss.android.ugc.aweme.feed.adapter.playerview.EmptyFeedPlayerView";
    private static final String SIMPLE = "com.ss.android.ugc.aweme.ui.feed.cell.BaseSimpleFeedViewCell";
    private static final String SLIDES = "com.ss.android.ugc.aweme.ui.feed.photos.assem.FeedPhotoSlideComponent";
    private static final String FULL = "com.ss.android.ugc.aweme.feed.adapter.FullFeedVideoViewHolder";

    public static void main(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException("Pass TikTok APKs");
        for (String path : args) verify(path);
    }

    private static void verify(String path) throws Exception {
        Map<String, ClassDef> types = new LinkedHashMap<>();
        Map<String, String> parents = new LinkedHashMap<>();
        List<ClassDef> photoPagers = new ArrayList<>();
        for (String name : List.of(FeedTargets.BASE, FeedTargets.CELL, FeedTargets.ITEM, PLAYER,
                FeedTargets.AWEME, FeedTargets.PHOTOS, SIMPLE, EMPTY, SLIDES, FULL)) {
            types.put(descriptor(name), null);
        }
        try (ZipFile zip = new ZipFile(path)) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                if (!entry.getName().matches("classes(?:[0-9]+)?\\.dex")) continue;
                try (InputStream input = zip.getInputStream(entry)) {
                    byte[] bytes = input.readAllBytes();
                    boolean hasPagerApi = contains(bytes, "getOnFYP".getBytes(StandardCharsets.UTF_8));
                    for (ClassDef type : new DexBackedDexFile(Opcodes.getDefault(), bytes).getClasses()) {
                        parents.put(type.getType(), type.getSuperclass());
                        if (types.containsKey(type.getType()) && types.put(type.getType(), type) != null) {
                            throw new IllegalStateException("Duplicate " + type.getType());
                        }
                        if (hasPagerApi && find(type, "getOnFYP", "Z", List.of()) != null
                                && find(type, "setOnFYP", "V", List.of("Z")) != null
                                && find(type, "getEnterFrom", "Ljava/lang/String;", List.of()) != null) photoPagers.add(type);
                    }
                }
            }
        }
        if (types.containsValue(null)) throw new IllegalStateException("Missing cell/player classes in " + path);
        ClassDef base = types.get(descriptor(FeedTargets.BASE));
        ClassDef cell = types.get(descriptor(FeedTargets.CELL));
        ClassDef item = types.get(descriptor(FeedTargets.ITEM));
        ClassDef player = types.get(descriptor(PLAYER));
        require(cell.getSuperclass().equals(base.getType()), "Cell superclass");
        Method bind = unique(base, "V", List.of("I", item.getType()), true);
        Method mediaBind = unique(cell, "V", List.of(descriptor(FeedTargets.AWEME), "I", "Z"), false);
        List<Field> currentItems = new ArrayList<>();
        for (Field field : base.getFields()) {
            if ((field.getAccessFlags() & 8) == 0 && field.getType().equals(item.getType())) currentItems.add(field);
        }
        require(currentItems.size() == 1, "Unique current VideoItemParams field");
        Field currentItem = currentItems.get(0);
        require(fields(mediaBind, "IGET_OBJECT").stream().anyMatch(field -> field.toString().equals(currentItem.toString())),
                "Ordinary media bind uses the holder's current VideoItemParams");
        require(callsOwner(mediaBind, "Lcom/bytedance/ext_power_list/AssemReusedContainer;"),
                "Ordinary media bind updates reused components directly");
        require(!calls(mediaBind, bind), "Regression: ordinary media bind bypasses the old hook");
        boolean calledByCell = false;
        for (Method method : cell.getMethods()) calledByCell |= calls(method, mediaBind);
        require(calledByCell, "Ordinary media bind is called by the real cell, not a disconnected API");
        for (String name : List.of(FULL, SIMPLE, FeedTargets.PHOTOS)) {
            ClassDef type = types.get(descriptor(name));
            require(subtype(type.getType(), cell.getType(), parents), "Concrete holder inherits VideoViewCell: " + name);
            require(find(type, mediaBind.getName(), "V", List.of(descriptor(FeedTargets.AWEME), "I", "Z")) == null,
                    "Concrete holder does not override the new media hook: " + name);
        }
        Method layer = unique(cell, GROUP, List.of(), true);
        require(find(base, "getContainerView", VIEW, List.of()) != null, "Cell root getter");
        require(find(item, "getEventType", "Ljava/lang/String;", List.of()) != null, "Item event getter");
        require(find(cell, "getEventType", "Ljava/lang/String;", List.of()) != null, "Cell event getter");
        require(find(cell, "unBind", "V", List.of()) != null, "Recycle callback");
        require(find(cell, "onDestroyView", "V", List.of()) != null, "Destroy callback");
        Method video = find(cell, "getVideoView", VIEW, List.of());
        require(video != null, "Video view getter");
        List<FieldReference> videoFields = fields(video, "IGET_OBJECT");
        List<FieldReference> layerFields = fields(layer, "IGET_OBJECT");
        require(videoFields.size() == 1 && layerFields.size() == 1
                && videoFields.get(0).toString().equals(layerFields.get(0).toString()),
                "Video and container must use the same player instance");
        Method playerLayer = find(player, layer.getName(), GROUP, List.of());
        require(playerLayer != null, "Concrete player container getter");
        List<FieldReference> containers = fields(playerLayer, "IGET_OBJECT");
        require(containers.size() == 1 && containers.get(0).getType().equals(GROUP), "Player container field");
        boolean constructorStoresContainer = false;
        for (Method method : player.getDirectMethods()) {
            if (!method.getName().equals("<init>") || method.getParameterTypes().isEmpty()
                    || !method.getParameterTypes().get(0).equals(GROUP)) continue;
            for (FieldReference field : fields(method, "IPUT_OBJECT")) {
                constructorStoresContainer |= field.toString().equals(containers.get(0).toString());
            }
        }
        require(constructorStoresContainer, "Player retains its supplied container");
        boolean bindsItem = false;
        for (Instruction instruction : bind.getImplementation().getInstructions()) {
            if (!(instruction instanceof ReferenceInstruction)) continue;
            Object reference = ((ReferenceInstruction) instruction).getReference();
            if (reference instanceof MethodReference) {
                MethodReference called = (MethodReference) reference;
                bindsItem |= called.getParameterTypes().contains(item.getType())
                        || called.getDefiningClass().contains("AssemReusedContainer");
            }
        }
        require(bindsItem, "Bind callback reaches the reused container/item path");
        ClassDef photos = types.get(descriptor(FeedTargets.PHOTOS));
        require(subtype(photos.getType(), cell.getType(), parents), "Photo holder inherits the same final bind hook");
        verifyPhotoLifecycle(photos, cell, types, "unBind");
        verifyPhotoLifecycle(photos, cell, types, "onDestroyView");
        Method emptyLayer = find(types.get(descriptor(EMPTY)), layer.getName(), GROUP, List.of());
        require(emptyLayer != null && emptyLayer.getImplementation() != null, "Empty player container getter");
        List<Instruction> emptyCode = new ArrayList<>();
        emptyLayer.getImplementation().getInstructions().forEach(emptyCode::add);
        require(emptyCode.size() == 2 && emptyCode.get(0) instanceof NarrowLiteralInstruction
                && ((NarrowLiteralInstruction) emptyCode.get(0)).getNarrowLiteral() == 0
                && emptyCode.get(1).getOpcode().name().equals("RETURN_OBJECT"), "Photo empty-player getter returns null");
        require(photoPagers.size() == 1, "Unique photo pager API: " + photoPagers.size());
        ClassDef pager = photoPagers.get(0);
        require(subtype(pager.getType(), GROUP, parents), "Photo pager is a ViewGroup");
        Method layoutId = find(types.get(descriptor(SLIDES)), "contentLayoutId", "I", List.of());
        require(layoutId != null && layoutId.getImplementation() != null, "Photo layout API");
        int photoLayout = 0;
        for (Instruction instruction : layoutId.getImplementation().getInstructions()) {
            if (instruction instanceof NarrowLiteralInstruction) photoLayout = ((NarrowLiteralInstruction) instruction).getNarrowLiteral();
        }
        require(photoLayout > 0, "Photo component supplies a layout resource");
        List<String> layouts = verifyPhotoXml(path, pager.getType());
        System.out.println("PASS " + path + ": bind=" + bind.getName() + "; player=" + layer.getName()
                + "; mediaBind=" + mediaBind.getName() + "; currentItem=" + currentItem.getName()
                + "; ordinary bind bypasses legacy hook"
                + "; photoPager=" + pager.getType() + "; photoLayoutId=0x" + Integer.toHexString(photoLayout)
                + "; photo XML=" + layouts + "; video/photo lifecycle and homepage event API verified");
    }

    private static boolean calls(Method method, Method target) {
        if (method.getImplementation() == null) return false;
        for (Instruction instruction : method.getImplementation().getInstructions()) {
            if (!(instruction instanceof ReferenceInstruction)) continue;
            Object reference = ((ReferenceInstruction) instruction).getReference();
            if (reference instanceof MethodReference && reference.toString().equals(target.toString())) return true;
        }
        return false;
    }

    private static boolean callsOwner(Method method, String owner) {
        if (method.getImplementation() == null) return false;
        for (Instruction instruction : method.getImplementation().getInstructions()) {
            if (!(instruction instanceof ReferenceInstruction)) continue;
            Object reference = ((ReferenceInstruction) instruction).getReference();
            if (reference instanceof MethodReference && ((MethodReference) reference).getDefiningClass().equals(owner)) return true;
        }
        return false;
    }

    private static boolean subtype(String type, String ancestor, Map<String, String> parents) {
        for (int i = 0; type != null && i < 128; i++, type = parents.get(type)) {
            if (type.equals(ancestor)) return true;
        }
        return false;
    }

    private static void verifyPhotoLifecycle(ClassDef photos, ClassDef cell, Map<String, ClassDef> types, String name) {
        for (ClassDef type = photos; !type.getType().equals(cell.getType()); type = types.get(type.getSuperclass())) {
            require(types.containsKey(type.getSuperclass()), "Known photo lifecycle superclass " + type.getSuperclass());
            Method method = find(type, name, "V", List.of());
            if (method == null) continue;
            require(method.getImplementation() != null, "Implemented photo lifecycle " + name);
            boolean callsSuper = false;
            for (Instruction instruction : method.getImplementation().getInstructions()) {
                if (!instruction.getOpcode().name().startsWith("INVOKE_SUPER") || !(instruction instanceof ReferenceInstruction)) continue;
                Object reference = ((ReferenceInstruction) instruction).getReference();
                if (!(reference instanceof MethodReference)) continue;
                MethodReference call = (MethodReference) reference;
                callsSuper |= call.getName().equals(name) && call.getReturnType().equals("V")
                        && call.getParameterTypes().isEmpty();
            }
            require(callsSuper, "Photo lifecycle reaches the hooked VideoViewCell." + name);
        }
    }

    private static List<String> verifyPhotoXml(String path, String descriptor) throws Exception {
        String widget = descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
        byte[] utf8 = widget.getBytes(StandardCharsets.UTF_8), utf16 = widget.getBytes(StandardCharsets.UTF_16LE);
        List<String> layouts = new ArrayList<>();
        try (ZipFile zip = new ZipFile(path)) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                if (!entry.getName().endsWith(".xml") || entry.getSize() > 1_000_000) continue;
                byte[] bytes;
                try (InputStream input = zip.getInputStream(entry)) { bytes = input.readAllBytes(); }
                if (!contains(bytes, utf8) && !contains(bytes, utf16)) continue;
                var parsed = BinaryXmlReader.parse(bytes);
                require(parsed.isOk(), "Photo binary XML is readable: " + entry.getName());
                XmlElement root = parsed.value().root;
                List<XmlElement> pagers = root.descendantsNamed(widget);
                if (pagers.isEmpty()) continue;
                require(pagers.size() == 1 && pagers.get(0).parent == root, "Single top-level photo pager");
                require(root.name.equals("androidx.constraintlayout.widget.ConstraintLayout") || root.name.equals("FrameLayout"),
                        "Photo pager uses a supported overlapping parent");
                require(root.children.size() > 1 && root.children.get(0) == pagers.get(0), "Photo controls are AFTER the pager");
                layouts.add(entry.getName());
            }
        }
        require(!layouts.isEmpty(), "Real photo layout with controls above pager");
        return layouts;
    }

    private static boolean contains(byte[] bytes, byte[] needle) {
        outer: for (int at = 0; at <= bytes.length - needle.length; at++) {
            for (int i = 0; i < needle.length; i++) if (bytes[at + i] != needle[i]) continue outer;
            return true;
        }
        return false;
    }

    private static Method unique(ClassDef type, String result, List<String> args, boolean isFinal) {
        List<Method> matches = new ArrayList<>();
        for (Method method : type.getMethods()) {
            int flags = method.getAccessFlags();
            if ((flags & 0x9) == 1 && (!isFinal || (flags & 0x10) != 0)
                    && method.getReturnType().equals(result) && method.getParameterTypes().equals(args)) matches.add(method);
        }
        require(matches.size() == 1, "Unique signature in " + type.getType() + ": " + matches);
        return matches.get(0);
    }

    private static Method find(ClassDef type, String name, String result, List<String> args) {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getReturnType().equals(result)
                    && method.getParameterTypes().equals(args) && (method.getAccessFlags() & 0x9) == 1) return method;
        }
        return null;
    }

    private static List<FieldReference> fields(Method method, String opcode) {
        List<FieldReference> result = new ArrayList<>();
        require(method.getImplementation() != null, "Implemented method " + method);
        for (Instruction instruction : method.getImplementation().getInstructions()) {
            if (instruction.getOpcode().name().equals(opcode) && instruction instanceof ReferenceInstruction) {
                result.add((FieldReference) ((ReferenceInstruction) instruction).getReference());
            }
        }
        return result;
    }

    private static String descriptor(String name) { return "L" + name.replace('.', '/') + ";"; }
    private static void require(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException(detail);
    }
}
