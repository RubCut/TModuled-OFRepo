package dev.moduled.download;

import dev.moduled.discovery.DexScanner;
import dev.moduled.discovery.DexScanner.Code;
import dev.moduled.discovery.DexScanner.FieldRef;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finds selector roles from actual getter calls and field accesses, never obfuscated names. */
final class DownloadTargetDiscovery {
    private static final String STRING = "Ljava/lang/String;";

    static final class Spec {
        final String owner, address, cache, watermark, scene;
        final Map<String, Boolean> methods;
        Spec(String owner, String address, String cache, String watermark, String scene, Map<String, Boolean> methods) {
            this.owner = owner; this.address = address; this.cache = cache;
            this.watermark = watermark; this.scene = scene;
            this.methods = new LinkedHashMap<>(methods);
        }
    }

    static List<Spec> findInApks(Iterable<File> apks, String video, String url, String aweme) throws IOException {
        return findInApks(apks, video, url, aweme, null);
    }

    static List<Spec> findInApks(Iterable<File> apks, String video, String url, String aweme,
                                 File cacheDirectory) throws IOException {
        Map<String, List<Code>> candidates = new LinkedHashMap<>();
        DexScanner.scanApksCached(apks, cacheDirectory, "download-selectors-v1:" + video + ":" + url + ":" + aweme,
                null, (method, access) -> (access & 8) == 0 && method.result.equals("V")
                && (method.parameters.equals(List.of(aweme)) || method.parameters.equals(Arrays.asList(aweme, "Z"))),
                code -> collect(candidates, code, video));
        return resolve(candidates, url);
    }

    static List<Spec> findInDex(byte[] bytes, String video, String url, String aweme) throws IOException {
        Map<String, List<Code>> candidates = new LinkedHashMap<>();
        DexScanner.scanDex(bytes, null, (method, access) -> (access & 8) == 0 && method.result.equals("V")
                && (method.parameters.equals(List.of(aweme)) || method.parameters.equals(Arrays.asList(aweme, "Z"))),
                code -> collect(candidates, code, video));
        return resolve(candidates, url);
    }

    private static void collect(Map<String, List<Code>> candidates, Code code, String video) {
        if (code.calls(video, "getDownloadAddr") || code.calls(video, "getDownloadNoWatermarkAddr")
                || code.calls(video, "getPlayAddr") || code.calls(video, "getPlayAddrH264")) {
            candidates.computeIfAbsent(code.method.owner, ignored -> new ArrayList<>()).add(code);
        }
    }

    private static List<Spec> resolve(Map<String, List<Code>> candidates, String url) {
        List<Spec> found = new ArrayList<>();
        for (Map.Entry<String, List<Code>> entry : candidates.entrySet()) {
            String owner = entry.getKey();
            Set<FieldRef> addresses = new LinkedHashSet<>(), caches = new LinkedHashSet<>();
            Set<FieldRef> watermarks = new LinkedHashSet<>(), scenes = new LinkedHashSet<>();
            Map<String, Boolean> methods = new LinkedHashMap<>();
            boolean downloadScene = false;
            for (Code code : entry.getValue()) {
                downloadScene |= code.strings.contains("download");
                for (FieldRef field : code.writes) {
                    if (!field.owner.equals(owner)) continue;
                    if (field.type.equals(url)) addresses.add(field);
                    if (field.type.equals(STRING)) caches.add(field);
                    if (field.type.equals("Z")) watermarks.add(field);
                }
                for (FieldRef field : code.reads) {
                    if (field.owner.equals(owner) && field.type.equals(STRING)) scenes.add(field);
                }
                methods.put(code.method.name + (code.method.parameters.size() == 2 ? ":Z" : ""),
                        code.method.parameters.size() == 2);
            }
            scenes.removeAll(caches);
            // Every role must be unambiguous; similar layouts alone do not qualify.
            if (!downloadScene || addresses.size() != 1 || caches.size() != 1
                    || watermarks.size() != 1 || scenes.size() != 1) continue;
            FieldRef address = addresses.iterator().next(), cache = caches.iterator().next();
            FieldRef watermark = watermarks.iterator().next(), scene = scenes.iterator().next();
            boolean verified = true;
            for (Code code : entry.getValue()) {
                verified &= code.writes.contains(address) && code.writes.contains(cache) && code.calls(url, "getUri");
            }
            if (!verified) continue;
            found.add(new Spec(DexScanner.className(owner), address.name, cache.name, watermark.name, scene.name, methods));
        }
        return found;
    }
}
