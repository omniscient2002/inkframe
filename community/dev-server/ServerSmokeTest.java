import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/**
 * Automated end-to-end integration & security smoke test for InkframeDevServer v5 + Web PWA.
 */
public class ServerSmokeTest {
    static int passed = 0;

    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        passed++;
        System.out.println("PASS: " + msg);
    }

    static HttpURLConnection req(String url, String method, String extraHeader, String extraVal) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(6000);
        c.setReadTimeout(12000);
        if (extraHeader != null) c.setRequestProperty(extraHeader, extraVal);
        return c;
    }

    static String readBody(HttpURLConnection c) throws Exception {
        InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) return "";
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        }
    }

    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0].replaceAll("/+$", "") : "http://127.0.0.1:18766";

        // 1. Health + CORS
        HttpURLConnection h = req(base + "/health", "GET", "Origin", "https://inkframe.pages.dev");
        check(h.getResponseCode() == 200, "/health returns 200");
        check("*".equals(h.getHeaderField("Access-Control-Allow-Origin")), "CORS header present on /health");
        String hBody = readBody(h);
        check(hBody.contains("\"v5\"") && hBody.contains("\"webEnabled\":true"), "/health reports v5 + webEnabled=true");

        // 2. CORS preflight OPTIONS
        HttpURLConnection opt = req(base + "/inkframe/feed", "OPTIONS", "Origin", "https://inkframe.pages.dev");
        check(opt.getResponseCode() == 204, "OPTIONS preflight returns 204");

        // 3. Static Web PWA files & path-traversal defense
        HttpURLConnection idx = req(base + "/", "GET", null, null);
        check(idx.getResponseCode() == 200, "Root / serves Web PWA index.html");
        check(readBody(idx).contains("Inkframe"), "index.html contains Inkframe shell");

        HttpURLConnection js = req(base + "/src/app.js", "GET", null, null);
        check(js.getResponseCode() == 200 && String.valueOf(js.getContentType()).contains("javascript"), "/src/app.js serves JS module");

        HttpURLConnection cat = req(base + "/data/catalogs.js", "GET", null, null);
        check(cat.getResponseCode() == 200 && readBody(cat).contains("CATALOGS"), "/data/catalogs.js serves unified catalog");

        HttpURLConnection trav = req(base + "/../community/stage.secrets.env", "GET", null, null);
        check(trav.getResponseCode() == 404, "Path traversal outside web/ blocked with 404");

        // 4. Remote Digital Store Config
        HttpURLConnection cfg = req(base + "/inkframe/store/config", "GET", null, null);
        String cfgBody = readBody(cfg);
        check(cfg.getResponseCode() == 200 && cfgBody.contains("\"digitalOnly\":true"), "/inkframe/store/config returns digitalOnly=true");

        // 5. Community ETag / 304 Not Modified
        HttpURLConnection feed1 = req(base + "/inkframe/feed?sort=hot", "GET", null, null);
        check(feed1.getResponseCode() == 200, "/inkframe/feed returns 200");
        String etag = feed1.getHeaderField("ETag");
        check(etag != null && !etag.isBlank(), "/inkframe/feed returns ETag");
        readBody(feed1);
        HttpURLConnection feed2 = req(base + "/inkframe/feed?sort=hot", "GET", "If-None-Match", etag);
        check(feed2.getResponseCode() == 304, "/inkframe/feed returns 304 Not Modified on matching ETag");

        // 6. SSRF defense on RSS & open-article proxies
        HttpURLConnection ssrf1 = req(base + "/inkframe/proxy/rss?url=" + URLEncoder.encode("http://127.0.0.1:18766/health", "UTF-8"), "GET", null, null);
        check(ssrf1.getResponseCode() == 403, "SSRF loopback blocked on /proxy/rss (403)");
        HttpURLConnection ssrf2 = req(base + "/inkframe/proxy/rss?url=" + URLEncoder.encode("http://169.254.169.254/latest/meta-data/", "UTF-8"), "GET", null, null);
        check(ssrf2.getResponseCode() == 403, "SSRF cloud metadata blocked on /proxy/rss (403)");
        HttpURLConnection ssrf3 = req(base + "/inkframe/proxy/article?url=" + URLEncoder.encode("http://127.0.0.1:18766/health", "UTF-8"), "GET", null, null);
        check(ssrf3.getResponseCode() == 403, "SSRF loopback blocked on /proxy/article (403)");
        HttpURLConnection paywallBlock = req(base + "/inkframe/proxy/article?url=" + URLEncoder.encode("https://www.economist.com/leaders/test", "UTF-8"), "GET", null, null);
        check(paywallBlock.getResponseCode() == 403 && readBody(paywallBlock).contains("restricted-by-publisher"), "Restricted publisher host blocked on /proxy/article (403)");

        // 7. Live RSS proxy + cache hit verification
        String rssUrl = base + "/inkframe/proxy/rss?url=" + URLEncoder.encode("https://feeds.npr.org/510318/podcast.xml", "UTF-8");
        HttpURLConnection rss1 = req(rssUrl, "GET", null, null);
        check(rss1.getResponseCode() == 200 && readBody(rss1).contains("<rss"), "Live RSS proxy returns valid XML");
        HttpURLConnection rss2 = req(rssUrl, "GET", null, null);
        check(rss2.getResponseCode() == 200, "Second RSS proxy request succeeds from TTL cache");
        readBody(rss2);

        HttpURLConnection met = req(base + "/metrics", "GET", null, null);
        String metBody = readBody(met);
        check(met.getResponseCode() == 200 && metBody.contains("\"rssProxyHits\":") && !metBody.contains("\"rssProxyHits\":0"), "/metrics confirms RSS proxy cache hit >= 1");

        // 8. Community Challenges, Daily Prompt & Leaderboard endpoints
        HttpURLConnection chGet = req(base + "/inkframe/challenges", "GET", null, null);
        String chBody = readBody(chGet);
        check(chGet.getResponseCode() == 200 && chBody.contains("\"dailyPrompt\"") && chBody.contains("\"leaderboard\""), "/inkframe/challenges returns dailyPrompt, challenges & leaderboard");

        HttpURLConnection chCheckin = req(base + "/inkframe/challenges/checkin", "POST", "Content-Type", "application/x-www-form-urlencoded");
        chCheckin.setDoOutput(true);
        try (OutputStream os = chCheckin.getOutputStream()) { os.write("id=ch-streak-sprint".getBytes(StandardCharsets.UTF_8)); }
        String ciBody = readBody(chCheckin);
        check(chCheckin.getResponseCode() == 200 && ciBody.contains("\"xpAwarded\""), "POST /inkframe/challenges/checkin awards XP");

        HttpURLConnection brNote = req(base + "/inkframe/buddy-read", "POST", "Content-Type", "application/x-www-form-urlencoded");
        brNote.setDoOutput(true);
        try (OutputStream os = brNote.getOutputStream()) { os.write("id=28&chapter=6&note=That+EVA+sequence+was+incredible!".getBytes(StandardCharsets.UTF_8)); }
        String brBody = readBody(brNote);
        check(brNote.getResponseCode() == 200 && brBody.contains("\"chapterNotes\""), "POST /inkframe/buddy-read saves spoiler-locked chapter note");

        System.out.println("ALL_SERVER_SMOKE_TESTS_PASSED=" + passed);
    }
}
