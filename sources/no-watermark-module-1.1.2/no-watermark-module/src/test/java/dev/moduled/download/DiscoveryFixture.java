package dev.moduled.download;

/** Real DEX fixture: member names deliberately bear no relation to TikTok 48.0.4. */
public class DiscoveryFixture {
    public static class Url {
        public String getUri() { return "fixture"; }
        public java.util.List<String> getUrlList() { return java.util.List.of("https://cdn.example/clean.mp4"); }
    }
    public static class Video {
        public Url getDownloadAddr() { return new Url(); }
        public Url getDownloadNoWatermarkAddr() { return new Url(); }
        public Url getPlayAddr() { return new Url(); }
    }
    public static class Aweme {
        public Video getVideo() { return new Video(); }
    }
    public static class H264Video {
        public final Url source = new Url();
        public Url getDownloadAddr() { return null; }
        public Url getPlayAddrH264() { return source; }
    }
    public static class H264Aweme { public H264Video getVideo() { return new H264Video(); } }
    public static class CleanOnlyVideo {
        public final Url source = new Url();
        public Url getDownloadAddr() { return null; }
        public Url getDownloadNoWatermarkAddr() { return source; }
    }
    public static class CleanOnlyAweme { public CleanOnlyVideo getVideo() { return new CleanOnlyVideo(); } }
    public static class Renamed {
        private Url selected;
        private String fingerprint;
        private boolean stamp;
        private boolean requestedStamp;
        private String destination = "download";
        public void choose(Aweme post) {
            if ("download".equals(destination)) selected = post.getVideo().getDownloadAddr();
            fingerprint = selected.getUri();
            stamp = requestedStamp;
        }
        public void alternate(Aweme post, boolean flag) {
            if ("download".equals(destination)) selected = post.getVideo().getDownloadNoWatermarkAddr();
            fingerprint = selected.getUri();
            stamp = flag;
        }
    }
    public static class OtherNames {
        public String where = "download", cache;
        public Url media;
        public boolean draw;
        public void a(Aweme post) {
            if (where.equals("download")) media = post.getVideo().getDownloadAddr();
            cache = media.getUri(); draw = false;
        }
    }
    public static class SimilarButUnrelated {
        public String scene = "download", cache;
        public Url address;
        public boolean watermark;
        public void method(Aweme post) { address = new Url(); cache = scene; watermark = true; }
    }
    public static class Ambiguous {
        public String scene = "download", cache;
        public Url first, second;
        public boolean watermark;
        public void method(Aweme post) {
            first = post.getVideo().getDownloadAddr(); second = first;
            cache = scene; watermark = true;
        }
    }
    public static int payloads(int index) {
        int[] values = {3, 1, 5, 4, 6, 2, 7};
        switch (index) {
            case 1: return values[0]; case 8: return values[1]; case 41: return values[2];
            case 92: return values[3]; default: return values[index % values.length];
        }
    }
}
