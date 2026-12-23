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

    static String computeTotp(String base32Secret, long step) throws Exception {
        String alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        String clean = base32Secret.toUpperCase().replaceAll("[^A-Z2-7]", "");
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int buf = 0, bits = 0;
        for (int i = 0; i < clean.length(); i++) {
            int v = alpha.indexOf(clean.charAt(i));
            if (v < 0) continue;
            buf = (buf << 5) | v; bits += 5;
            if (bits >= 8) { baos.write((buf >> (bits - 8)) & 0xFF); bits -= 8; }
        }
        byte[] msg = new byte[8];
        long t = step;
        for (int i = 7; i >= 0; i--) { msg[i] = (byte) (t & 0xFF); t >>>= 8; }
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
        mac.init(new javax.crypto.spec.SecretKeySpec(baos.toByteArray(), "HmacSHA1"));
        byte[] h = mac.doFinal(msg);
        int off = h[h.length - 1] & 0x0F;
        int bin = ((h[off] & 0x7F) << 24) | ((h[off + 1] & 0xFF) << 16) | ((h[off + 2] & 0xFF) << 8) | (h[off + 3] & 0xFF);
        return String.format("%06d", bin % 1_000_000);
    }

    static HttpURLConnection postAuth(String url, String token, String formBody) throws Exception {
        HttpURLConnection c = req(url, "POST", "Content-Type", "application/x-www-form-urlencoded");
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        c.setDoOutput(true);
        try (OutputStream os = c.getOutputStream()) { os.write((formBody == null ? "" : formBody).getBytes(StandardCharsets.UTF_8)); }
        return c;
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

        // 8. Provisioned owner login & strict 401 checks before authenticated tests
        HttpURLConnection unauthMe = req(base + "/inkframe/profile/me", "GET", null, null);
        check(unauthMe.getResponseCode() == 401, "GET /inkframe/profile/me rejects unauthenticated access (401)");
        HttpURLConnection unauthSess = req(base + "/inkframe/auth/sessions", "GET", null, null);
        check(unauthSess.getResponseCode() == 401, "GET /inkframe/auth/sessions rejects unauthenticated access (401)");
        HttpURLConnection unauthBill = req(base + "/inkframe/billing/status", "GET", null, null);
        check(unauthBill.getResponseCode() == 401, "GET /inkframe/billing/status rejects unauthenticated access (401)");
        HttpURLConnection unauthDm = req(base + "/inkframe/messages", "GET", null, null);
        check(unauthDm.getResponseCode() == 401, "GET /inkframe/messages rejects unauthenticated access (401)");
        HttpURLConnection unauthDel = postAuth(base + "/inkframe/posts/delete", null, "id=35");
        check(unauthDel.getResponseCode() == 401, "POST /inkframe/posts/delete rejects unauthenticated access (401)");
        check("DENY".equals(unauthSess.getHeaderField("X-Frame-Options")), "Security header X-Frame-Options: DENY present");
        check(String.valueOf(unauthSess.getHeaderField("Cache-Control")).contains("no-store"), "Auth endpoint sets Cache-Control: no-store");

        HttpURLConnection ownerLogin = postAuth(base + "/inkframe/auth/login", null, "identifier=likhith@inkframe.app&password=" + URLEncoder.encode("Inkframe@2026!", "UTF-8"));
        String ownerLoginBody = readBody(ownerLogin);
        check(ownerLogin.getResponseCode() == 200 && ownerLoginBody.contains("\"authenticated\":true") && ownerLoginBody.contains("\"likhith\""), "Provisioned owner account likhith@inkframe.app signs in");
        java.util.regex.Matcher mOwnerTok = java.util.regex.Pattern.compile("\"token\":\"([^\"]+)\"").matcher(ownerLoginBody);
        check(mOwnerTok.find(), "Extracted owner Bearer token");
        String ownerTok = mOwnerTok.group(1);

        // Community Challenges, Daily Prompt & Leaderboard endpoints
        HttpURLConnection chGet = req(base + "/inkframe/challenges", "GET", null, null);
        String chBody = readBody(chGet);
        check(chGet.getResponseCode() == 200 && chBody.contains("\"dailyPrompt\"") && chBody.contains("\"leaderboard\""), "/inkframe/challenges returns dailyPrompt, challenges & leaderboard");

        HttpURLConnection chCheckin = postAuth(base + "/inkframe/challenges/checkin", ownerTok, "id=ch-streak-sprint");
        String ciBody = readBody(chCheckin);
        check(chCheckin.getResponseCode() == 200 && ciBody.contains("\"xpAwarded\""), "POST /inkframe/challenges/checkin awards XP");

        HttpURLConnection brNote = postAuth(base + "/inkframe/buddy-read", ownerTok, "id=28&chapter=6&note=That+EVA+sequence+was+incredible!");
        String brBody = readBody(brNote);
        check(brNote.getResponseCode() == 200 && brBody.contains("\"chapterNotes\""), "POST /inkframe/buddy-read saves spoiler-locked chapter note");

        // 9. Real User-Created Club, Invite, Join-by-Code, Applications, Poll, Buddy Read, Challenge, Reply Vote, Report & Delete
        HttpURLConnection createClub = postAuth(base + "/inkframe/clubs", ownerTok, "name=Midnight+Essays&description=Late-night+nonfiction+club&tag=Ideas&inviteOnly=1");
        String clubBody = readBody(createClub);
        check(createClub.getResponseCode() == 200 && clubBody.contains("\"created\":true") && clubBody.contains("\"inviteCode\":\"INK-"), "POST /inkframe/clubs creates invite-only club with invite code");

        java.util.regex.Matcher mClub = java.util.regex.Pattern.compile("\"id\":(\\d+)").matcher(clubBody);
        check(mClub.find(), "Extracted created club id");
        String clubId = mClub.group(1);
        java.util.regex.Matcher mCode = java.util.regex.Pattern.compile("\"inviteCode\":\"([^\"]+)\"").matcher(clubBody);
        check(mCode.find(), "Extracted invite code");
        String invCode = mCode.group(1);

        HttpURLConnection sendInv = postAuth(base + "/inkframe/clubs/invite", ownerTok, "clubId=" + clubId + "&personId=10&inviter=Likhith");
        String invBody = readBody(sendInv);
        check(sendInv.getResponseCode() == 200 && invBody.contains("\"invited\":true"), "POST /inkframe/clubs/invite sends real club invitation");

        HttpURLConnection joinCode = postAuth(base + "/inkframe/clubs/join-code", ownerTok, "code=" + URLEncoder.encode(invCode, "UTF-8"));
        String joinBody = readBody(joinCode);
        check(joinCode.getResponseCode() == 200 && joinBody.contains("\"joined\":true"), "POST /inkframe/clubs/join-code joins club by invite code");

        HttpURLConnection getApps = req(base + "/inkframe/membership/applications?id=" + clubId, "GET", "Authorization", "Bearer " + ownerTok);
        check(getApps.getResponseCode() == 200 && readBody(getApps).contains("\"applications\""), "GET /inkframe/membership/applications returns valid JSON");

        HttpURLConnection pubPoll = postAuth(base + "/inkframe/publishing", ownerTok, "club=" + clubId + "&title=Next+Weekend+Pick&text=Vote+now!&pollQuestion=Which+book+next?&pollOptions=Dune||Foundation||Hyperion");
        String pollPostBody = readBody(pubPoll);
        check(pubPoll.getResponseCode() == 200 && pollPostBody.contains("\"poll\"") && pollPostBody.contains("Foundation"), "POST /inkframe/publishing creates live user Poll");
        java.util.regex.Matcher mPost = java.util.regex.Pattern.compile("\"created\":true,\"id\":(\\d+)").matcher(pollPostBody);
        check(mPost.find(), "Extracted created poll post id");
        String pollPostId = mPost.group(1);

        HttpURLConnection pubBr = postAuth(base + "/inkframe/publishing", ownerTok, "club=" + clubId + "&title=Dune+Buddy+Read&text=Read+together!&buddyBook=Dune&buddyTotalChapters=20&buddyTargetChapter=5&buddyMilestoneNote=Chapter+5+spoiler+discussion");
        String brPostBody = readBody(pubBr);
        check(pubBr.getResponseCode() == 200 && brPostBody.contains("\"buddyRead\"") && brPostBody.contains("\"totalChapters\":20"), "POST /inkframe/publishing creates live user Buddy Read");

        HttpURLConnection createCh = postAuth(base + "/inkframe/challenges/create", ownerTok, "title=Weekend+Essay+Sprint&unit=essays&myGoal=3&xpReward=120");
        check(createCh.getResponseCode() == 200 && readBody(createCh).contains("\"created\":true"), "POST /inkframe/challenges/create creates user challenge");

        HttpURLConnection repVote = postAuth(base + "/inkframe/reactions", ownerTok, "id=35&reply=501&vote=1");
        check(repVote.getResponseCode() == 200 && readBody(repVote).contains("\"vote\":1"), "POST /inkframe/reactions supports reply upvoting");

        HttpURLConnection repPost = postAuth(base + "/inkframe/reports", ownerTok, "id=35&reason=Unmarked+spoilers");
        check(repPost.getResponseCode() == 200 && readBody(repPost).contains("\"reported\":true"), "POST /inkframe/reports records report cleanly");

        HttpURLConnection delOther = postAuth(base + "/inkframe/posts/delete", ownerTok, "id=35");
        check(delOther.getResponseCode() == 403, "POST /inkframe/posts/delete blocks deleting another user's post (403)");

        HttpURLConnection delOwn = postAuth(base + "/inkframe/posts/delete", ownerTok, "id=" + pollPostId);
        check(delOwn.getResponseCode() == 200 && readBody(delOwn).contains("\"deleted\":true"), "POST /inkframe/posts/delete deletes own post cleanly");

        // 10. Indie Creator Marketplace, Chapter Unlocks, Creator Tips & Viral Referral Ladder
        HttpURLConnection catGet = req(base + "/inkframe/creator/catalog", "GET", null, null);
        String catBody = readBody(catGet);
        check(catGet.getResponseCode() == 200 && catBody.contains("orig-101") && catBody.contains("\"creatorPct\":80") && catBody.contains("\"unlocked\":false"), "GET /inkframe/creator/catalog returns seeded Indie Originals with 80/20 split & locked Ch. 2");

        HttpURLConnection unlockCh = postAuth(base + "/inkframe/creator/unlock", ownerTok, "workId=orig-101&chapterId=ch-2");
        String unlockBody = readBody(unlockCh);
        check(unlockCh.getResponseCode() == 200 && unlockBody.contains("\"unlocked\":true") && unlockBody.contains("\"creatorShare\":8") && unlockBody.contains("filter kaapi"), "POST /inkframe/creator/unlock unlocks paid chapter & credits 80% creator share");

        HttpURLConnection tipCreator = postAuth(base + "/inkframe/creator/tip", ownerTok, "workId=orig-101&coins=20&sender=Likhith&message=Loved+this+chapter!");
        String tipBody = readBody(tipCreator);
        check(tipCreator.getResponseCode() == 200 && tipBody.contains("\"tipped\":true") && tipBody.contains("\"creatorShare\":18"), "POST /inkframe/creator/tip credits 90% tip share to creator");

        HttpURLConnection pubWork = postAuth(base + "/inkframe/creator/publish", ownerTok, "title=Starlight+Archivist&author=Likhith&format=book&genre=Sci-Fi&ch1Title=Opening+Signal&ch1Content=Beyond+the+ring+station,+the+library+beacon+kept+pulsing+through+the+void.&ch2Title=The+Cipher&ch2Content=Inside+the+vault,+ten+thousand+forgotten+books+hummed+back+to+life.&ch2Coins=15");
        String pubBody = readBody(pubWork);
        check(pubWork.getResponseCode() == 200 && pubBody.contains("\"created\":true") && pubBody.contains("Starlight Archivist"), "POST /inkframe/creator/publish creates live user Indie Original");

        HttpURLConnection refGet = req(base + "/inkframe/referral/status?handle=likhith", "GET", null, null);
        String refBody = readBody(refGet);
        check(refGet.getResponseCode() == 200 && refBody.contains("\"code\":\"REF-") && refBody.contains("Founding Luminary") && !refBody.contains("Inkframe Coins"), "GET /inkframe/referral/status returns coin-free referral milestones");

        HttpURLConnection refClaim = postAuth(base + "/inkframe/referral/claim", ownerTok, "code=REF-MAYA26&friendName=Maya+Lin");
        String claimBody = readBody(refClaim);
        check(refClaim.getResponseCode() == 200 && claimBody.contains("\"claimed\":true") && claimBody.contains("\"bonusProDays\":7"), "POST /inkframe/referral/claim awards two-sided Pro days");

        HttpURLConnection refDup = postAuth(base + "/inkframe/referral/claim", ownerTok, "code=REF-MAYA26&friendName=Maya+Lin");
        check(refDup.getResponseCode() == 409, "POST /inkframe/referral/claim rejects duplicate referral code (409)");

        // 11. Universal eReader Auto-Delivery (Kobo Clara BW Sync API, OPDS 1.2, Wireless E-Ink Inbox, Upload & Indie Original EPUB3)
        HttpURLConnection erStatus = req(base + "/inkframe/ereader/status", "GET", null, null);
        String erStatusBody = readBody(erStatus);
        check(erStatus.getResponseCode() == 200 && erStatusBody.contains("\"koboApiEndpoint\"") && erStatusBody.contains("/opds\"") && erStatusBody.contains("\"pairCode\"") && erStatusBody.contains("Pride and Prejudice"), "GET /inkframe/ereader/status returns Kobo/OPDS/Inbox URLs & seeded books");

        HttpURLConnection erCfg = req(base + "/inkframe/ereader/config", "POST", "Content-Type", "application/x-www-form-urlencoded");
        erCfg.setDoOutput(true);
        try (OutputStream os = erCfg.getOutputStream()) { os.write("autoSendOnDownload=1&selectedDevice=kobo-clara-bw&kindleEmail=reader@kindle.com&pocketbookEmail=reader@pbsync.com".getBytes(StandardCharsets.UTF_8)); }
        String erCfgBody = readBody(erCfg);
        check(erCfg.getResponseCode() == 200 && erCfgBody.contains("\"saved\":true") && erCfgBody.contains("reader@kindle.com"), "POST /inkframe/ereader/config saves device & Kindle/PocketBook emails");

        HttpURLConnection erUpload = req(base + "/inkframe/ereader/upload?filename=My_Notes_Guide.txt&title=My+Notes+Guide&author=Alex+Reader", "POST", "Content-Type", "application/octet-stream");
        erUpload.setDoOutput(true);
        try (OutputStream os = erUpload.getOutputStream()) { os.write("Chapter One\n\nInkframe wirelessly delivers DRM-free books to Kobo Clara BW and every eReader.".getBytes(StandardCharsets.UTF_8)); }
        String erUpBody = readBody(erUpload);
        check(erUpload.getResponseCode() == 200 && erUpBody.contains("\"uploaded\":true") && erUpBody.contains("\"format\":\"epub\""), "POST /inkframe/ereader/upload packages TXT into real EPUB3 & queues for all eReaders");
        java.util.regex.Matcher mUuid = java.util.regex.Pattern.compile("\"uuid\":\"([^\"]+)\"").matcher(erUpBody);
        check(mUuid.find(), "Extracted uploaded eReader book UUID");
        String upUuid = mUuid.group(1);

        HttpURLConnection erQueueOrig = req(base + "/inkframe/ereader/queue", "POST", "Content-Type", "application/x-www-form-urlencoded");
        erQueueOrig.setDoOutput(true);
        try (OutputStream os = erQueueOrig.getOutputStream()) { os.write("creatorWorkId=orig-101".getBytes(StandardCharsets.UTF_8)); }
        String erOrigBody = readBody(erQueueOrig);
        check(erQueueOrig.getResponseCode() == 200 && erOrigBody.contains("\"queued\":true"), "POST /inkframe/ereader/queue packages Indie Original into EPUB3");

        HttpURLConnection erSsrf = req(base + "/inkframe/ereader/queue", "POST", "Content-Type", "application/x-www-form-urlencoded");
        erSsrf.setDoOutput(true);
        try (OutputStream os = erSsrf.getOutputStream()) { os.write("title=Bad&sourceUrl=http%3A%2F%2F127.0.0.1%3A18766%2Fhealth".getBytes(StandardCharsets.UTF_8)); }
        check(erSsrf.getResponseCode() == 403, "POST /inkframe/ereader/queue blocks SSRF loopback sourceUrl (403)");

        HttpURLConnection koboInit = req(base + "/kobo/inkframe-sync-token/v1/initialization", "GET", null, null);
        String koboInitBody = readBody(koboInit);
        check(koboInit.getResponseCode() == 200 && koboInitBody.contains("\"library_sync\"") && koboInitBody.contains("\"image_url_template\""), "Kobo /v1/initialization returns full Resources & image_url_template");

        HttpURLConnection koboSync = req(base + "/kobo/inkframe-sync-token/v1/library/sync", "GET", null, null);
        String koboSyncBody = readBody(koboSync);
        String syncTok = koboSync.getHeaderField("X-Kobo-SyncToken");
        check(koboSync.getResponseCode() == 200 && "done".equals(koboSync.getHeaderField("X-Kobo-Sync")) && syncTok != null && !syncTok.isBlank(), "Kobo /v1/library/sync emits X-Kobo-Sync & X-Kobo-SyncToken headers");
        check(koboSyncBody.contains("\"BookMetadata\"") && koboSyncBody.contains("\"DownloadUrls\"") && koboSyncBody.contains("\"DrmType\":\"None\"") && koboSyncBody.contains("My Notes Guide"), "Kobo /v1/library/sync includes BookMetadata, DownloadUrls & uploaded EPUB");

        HttpURLConnection koboSync2 = req(base + "/kobo/inkframe-sync-token/v1/library/sync", "GET", "X-Kobo-SyncToken", syncTok);
        String koboSync2Body = readBody(koboSync2);
        check(koboSync2.getResponseCode() == 200 && koboSync2Body.trim().equals("[]"), "Kobo incremental sync returns [] when client sync token is up-to-date");

        HttpURLConnection koboDl = req(base + "/kobo/inkframe-sync-token/download/" + upUuid + "/My_Notes_Guide.epub", "GET", null, null);
        check(koboDl.getResponseCode() == 200 && String.valueOf(koboDl.getContentType()).contains("epub+zip"), "Kobo download endpoint streams valid application/epub+zip binary");
        byte[] epubMagic = new byte[4];
        try (InputStream is = koboDl.getInputStream()) { is.read(epubMagic); }
        check(epubMagic[0] == 'P' && epubMagic[1] == 'K', "Downloaded EPUB starts with valid ZIP/EPUB PK signature");

        // Verify true Kobo KEPUB transform (koboSpan + book-columns inside EPUB ZIP)
        HttpURLConnection kepubReq = req(base + "/inkframe/ereader/download/" + upUuid + "/My_Notes_Guide.kepub.epub", "GET", null, null);
        check(kepubReq.getResponseCode() == 200 && "kepub".equalsIgnoreCase(kepubReq.getHeaderField("X-Inkframe-Format")),
            "KEPUB download returns 200 with X-Inkframe-Format: kepub");
        boolean foundKoboSpan = false;
        try (java.util.zip.ZipInputStream kzis = new java.util.zip.ZipInputStream(kepubReq.getInputStream())) {
            java.util.zip.ZipEntry ze;
            byte[] kbuf = new byte[4096];
            while ((ze = kzis.getNextEntry()) != null) {
                if (ze.getName().toLowerCase().endsWith(".xhtml")) {
                    ByteArrayOutputStream kbaos = new ByteArrayOutputStream();
                    int kn;
                    while ((kn = kzis.read(kbuf)) >= 0) kbaos.write(kbuf, 0, kn);
                    String kxhtml = kbaos.toString(StandardCharsets.UTF_8);
                    if (kxhtml.contains("koboSpan") && kxhtml.contains("book-columns")) {
                        foundKoboSpan = true;
                        break;
                    }
                }
            }
        }
        check(foundKoboSpan, "KEPUB ZIP XHTML contains koboSpan and book-columns markup");

        HttpURLConnection opds = req(base + "/opds", "GET", null, null);
        String opdsBody = readBody(opds);
        check(opds.getResponseCode() == 200 && String.valueOf(opds.getContentType()).contains("atom+xml") && opdsBody.contains("opds-spec.org/acquisition") && opdsBody.contains("My Notes Guide"), "GET /opds serves valid OPDS 1.2 Atom acquisition feed");

        HttpURLConnection inbox = req(base + "/ereader", "GET", null, null);
        String inboxBody = readBody(inbox);
        check(inbox.getResponseCode() == 200 && inboxBody.contains("Inkframe eReader Inbox") && inboxBody.contains("kepub.epub") && inboxBody.contains("My Notes Guide"), "GET /ereader serves E-Ink Wireless Inbox with EPUB & Kobo KEPUB links");

        HttpURLConnection erEmail = req(base + "/inkframe/ereader/email", "POST", "Content-Type", "application/x-www-form-urlencoded");
        erEmail.setDoOutput(true);
        try (OutputStream os = erEmail.getOutputStream()) { os.write(("uuid=" + upUuid + "&target=kindle").getBytes(StandardCharsets.UTF_8)); }
        String erEmailBody = readBody(erEmail);
        check(erEmail.getResponseCode() == 200 && erEmailBody.contains("reader@kindle.com") && erEmailBody.contains("downloadUrl"), "POST /inkframe/ereader/email responds cleanly for Kindle delivery");

        // 12. Universal Offline Book Format Conversion (FB2, HTML, RTF -> EPUB3 + Range 206 streaming + Deduplication)
        HttpURLConnection fb2Up = req(base + "/inkframe/ereader/upload?filename=Offline_Novel.fb2&title=Offline+Novel&author=Offline+Author", "POST", "Content-Type", "application/octet-stream");
        fb2Up.setDoOutput(true);
        try (OutputStream os = fb2Up.getOutputStream()) {
            os.write("<?xml version=\"1.0\"?><FictionBook><body><section><title><p>Part 1</p></title><p>Offline FictionBook synced cleanly to Kobo Clara BW.</p></section></body></FictionBook>".getBytes(StandardCharsets.UTF_8));
        }
        String fb2Body = readBody(fb2Up);
        check(fb2Up.getResponseCode() == 200 && fb2Body.contains("\"convertedToEpub\":true") && fb2Body.contains("\"format\":\"epub\""), "Offline .fb2 book auto-converts to EPUB3 on server");
        java.util.regex.Matcher mFb2 = java.util.regex.Pattern.compile("\"uuid\":\"([^\"]+)\"").matcher(fb2Body);
        check(mFb2.find(), "Extracted FB2 converted UUID");
        String fb2Uuid = mFb2.group(1);

        HttpURLConnection rangeReq = req(base + "/inkframe/ereader/download/" + fb2Uuid + "/Offline_Novel.epub", "GET", "Range", "bytes=0-31");
        check(rangeReq.getResponseCode() == 206 && String.valueOf(rangeReq.getHeaderField("Content-Range")).startsWith("bytes 0-31/"), "Disk-backed offline book download supports HTTP 206 Range streaming");

        HttpURLConnection htmlUp = req(base + "/inkframe/ereader/upload?filename=Saved_Essay.html&title=Saved+Essay", "POST", "Content-Type", "application/octet-stream");
        htmlUp.setDoOutput(true);
        try (OutputStream os = htmlUp.getOutputStream()) {
            os.write("<html><body><h1>Saved Essay</h1><p>Offline HTML book converted automatically to EPUB3.</p></body></html>".getBytes(StandardCharsets.UTF_8));
        }
        check(htmlUp.getResponseCode() == 200 && readBody(htmlUp).contains("\"convertedToEpub\":true"), "Offline .html book auto-converts to EPUB3 on server");

        // 13. Offline PDF + Companion Kobo EPUB3 syncs as EPUB3 on Kobo Clara BW
        HttpURLConnection pdfUp = req(base + "/inkframe/ereader/upload?filename=My_Resume.pdf&title=My+Resume", "POST", "Content-Type", "application/octet-stream");
        pdfUp.setDoOutput(true);
        try (OutputStream os = pdfUp.getOutputStream()) { os.write("%PDF-1.4\n%TestPDF\n%%EOF".getBytes(StandardCharsets.UTF_8)); }
        String pdfBody = readBody(pdfUp);
        check(pdfUp.getResponseCode() == 200 && pdfBody.contains("\"format\":\"pdf\""), "Offline PDF uploads cleanly");
        java.util.regex.Matcher mPdf = java.util.regex.Pattern.compile("\"uuid\":\"([^\"]+)\"").matcher(pdfBody);
        check(mPdf.find(), "Extracted uploaded PDF UUID");
        String pdfUuid = mPdf.group(1);

        // Fetch valid EPUB bytes from fb2Uuid and attach as Kobo companion for pdfUuid
        byte[] sampleEpubBytes;
        HttpURLConnection dlEpub = req(base + "/inkframe/ereader/download/" + fb2Uuid + "/sample.epub", "GET", null, null);
        try (InputStream is = dlEpub.getInputStream()) { sampleEpubBytes = is.readAllBytes(); }
        HttpURLConnection koboComp = req(base + "/inkframe/ereader/kobo-epub?uuid=" + pdfUuid, "POST", "Content-Type", "application/epub+zip");
        koboComp.setDoOutput(true);
        try (OutputStream os = koboComp.getOutputStream()) { os.write(sampleEpubBytes); }
        check(koboComp.getResponseCode() == 200 && readBody(koboComp).contains("\"koboReady\":true"), "POST /inkframe/ereader/kobo-epub attaches Kobo EPUB3 companion to PDF");

        HttpURLConnection koboSyncPdf = req(base + "/kobo/inkframe-sync-token/v1/library/sync", "GET", null, null);
        String kspBody = readBody(koboSyncPdf);
        check(koboSyncPdf.getResponseCode() == 200 && kspBody.contains("My Resume") && kspBody.contains("variant=kobo"), "Kobo /v1/library/sync delivers PDF companion as EPUB3 with variant=kobo");

        HttpURLConnection koboDlPdfComp = req(base + "/kobo/inkframe-sync-token/download/" + pdfUuid + "/My_Resume.epub?variant=kobo", "GET", null, null);
        check(koboDlPdfComp.getResponseCode() == 200 && String.valueOf(koboDlPdfComp.getContentType()).contains("epub+zip"), "Kobo companion download serves valid application/epub+zip");

        // 14. Queue Management: syncMode, safe Remove from Queue (keep on Kobo) & Clear Queue (prevent double sync)
        HttpURLConnection smCfg = req(base + "/inkframe/ereader/config", "POST", "Content-Type", "application/x-www-form-urlencoded");
        smCfg.setDoOutput(true);
        try (OutputStream os = smCfg.getOutputStream()) { os.write("syncMode=new_only".getBytes(StandardCharsets.UTF_8)); }
        check(smCfg.getResponseCode() == 200 && readBody(smCfg).contains("\"syncMode\":\"new_only\""), "POST /inkframe/ereader/config saves syncMode=new_only");

        HttpURLConnection rmQueue = req(base + "/inkframe/ereader/remove", "POST", "Content-Type", "application/x-www-form-urlencoded");
        rmQueue.setDoOutput(true);
        try (OutputStream os = rmQueue.getOutputStream()) { os.write(("uuid=" + pdfUuid + "&mode=queue").getBytes(StandardCharsets.UTF_8)); }
        String rmQBody = readBody(rmQueue);
        check(rmQueue.getResponseCode() == 200 && rmQBody.contains("\"mode\":\"queue\"") && !rmQBody.contains("My Resume"), "POST /inkframe/ereader/remove (mode=queue) removes book from queue without deleting from Kobo");

        HttpURLConnection clearQ = req(base + "/inkframe/ereader/clear", "POST", "Content-Type", "application/x-www-form-urlencoded");
        clearQ.setDoOutput(true);
        try (OutputStream os = clearQ.getOutputStream()) { os.write("mode=queue".getBytes(StandardCharsets.UTF_8)); }
        String clearBody = readBody(clearQ);
        check(clearQ.getResponseCode() == 200 && clearBody.contains("\"books\":[]"), "POST /inkframe/ereader/clear empties sync queue cleanly so only next new book syncs");

        // 15. Customizable Avatars, Club Pics & People Pics across Feed, Clubs, People & Discover
        HttpURLConnection clubPic = req(base + "/inkframe/avatar?kind=club&id=1", "GET", null, null);
        byte[] clubPng = new byte[4];
        try (InputStream is = clubPic.getInputStream()) { is.read(clubPng); }
        check(clubPic.getResponseCode() == 200 && String.valueOf(clubPic.getContentType()).contains("image/png") && (clubPng[0] & 0xFF) == 0x89 && clubPng[1] == 'P', "GET /inkframe/avatar?kind=club&id=1 serves valid PNG club pic");

        HttpURLConnection personPic = req(base + "/inkframe/avatar?kind=person&id=10", "GET", null, null);
        byte[] personPng = new byte[4];
        try (InputStream is = personPic.getInputStream()) { is.read(personPng); }
        check(personPic.getResponseCode() == 200 && String.valueOf(personPic.getContentType()).contains("image/png") && (personPng[0] & 0xFF) == 0x89 && personPng[1] == 'P', "GET /inkframe/avatar?kind=person&id=10 serves valid PNG person pic");

        HttpURLConnection setAv = postAuth(base + "/inkframe/profile/avatar", ownerTok, "mode=studio&bg=aurora&style=astronaut&accessory=stars&ring=neon&initials=LK");
        String setAvBody = readBody(setAv);
        check(setAv.getResponseCode() == 200 && setAvBody.contains("\"saved\":true") && setAvBody.contains("/inkframe/avatar?kind=person&id=1&v="), "POST /inkframe/profile/avatar saves custom avatar & increments cache-busting version");

        HttpURLConnection setClubAv = postAuth(base + "/inkframe/clubs/avatar", ownerTok, "clubId=1&mode=studio&bg=indigo&icon=planet&ring=gold");
        String setClubAvBody = readBody(setClubAv);
        check(setClubAv.getResponseCode() == 200 && setClubAvBody.contains("\"saved\":true") && setClubAvBody.contains("/inkframe/avatar?kind=club&id=1&v="), "POST /inkframe/clubs/avatar customizes club pic");

        HttpURLConnection discAv = req(base + "/inkframe/discover", "GET", null, null);
        String discAvBody = readBody(discAv);
        check(discAv.getResponseCode() == 200 && discAvBody.contains("/inkframe/avatar?kind=person") && discAvBody.contains("/inkframe/avatar?kind=club") && discAvBody.contains("\"clubAvatarUrl\"") && discAvBody.contains("\"authorAvatarUrl\""), "GET /inkframe/discover includes people pics, club pics & trending avatars");

        HttpURLConnection chAv = req(base + "/inkframe/challenges", "GET", null, null);
        String chAvBody = readBody(chAv);
        check(chAv.getResponseCode() == 200 && chAvBody.contains("/inkframe/avatar?kind=person&id=1&v="), "GET /inkframe/challenges leaderboard includes user's updated avatarUrl");

        // 16. Instagram-Style Community Profile (/inkframe/profile/me) & Direct Messages (/inkframe/messages)
        HttpURLConnection profMe = req(base + "/inkframe/profile/me", "GET", "Authorization", "Bearer " + ownerTok);
        String profMeBody = readBody(profMe);
        check(profMe.getResponseCode() == 200 && profMeBody.contains("\"followersCount\":4") && profMeBody.contains("\"followingCount\"") && profMeBody.contains("\"likedPosts\"") && profMeBody.contains("\"savedPosts\"") && profMeBody.contains("\"posts\""), "GET /inkframe/profile/me returns Instagram-style followers, following, posts, liked & saved posts");

        HttpURLConnection dmList = req(base + "/inkframe/messages", "GET", "Authorization", "Bearer " + ownerTok);
        String dmListBody = readBody(dmList);
        check(dmList.getResponseCode() == 200 && dmListBody.contains("\"threads\"") && dmListBody.contains("Maya Lin"), "GET /inkframe/messages returns Direct Message conversations");

        HttpURLConnection dmSend = postAuth(base + "/inkframe/messages/send", ownerTok, "peerId=10&text=Loved+Chapter+6!");
        String dmSendBody = readBody(dmSend);
        check(dmSend.getResponseCode() == 200 && dmSendBody.contains("\"sent\":true") && dmSendBody.contains("Loved Chapter 6!"), "POST /inkframe/messages/send sends real 1-on-1 DM");

        HttpURLConnection dmThread = req(base + "/inkframe/messages/thread?peerId=10", "GET", "Authorization", "Bearer " + ownerTok);
        String dmThreadBody = readBody(dmThread);
        check(dmThread.getResponseCode() == 200 && dmThreadBody.contains("Loved Chapter 6!") && dmThreadBody.contains("\"isMe\":true"), "GET /inkframe/messages/thread returns conversation history & marks read");

        // 17. Hardened Authentication, Weak-PW Policy, Fake-SSO Block, TOTP 2FA, Lockout & Recurring Billing
        HttpURLConnection prov = req(base + "/inkframe/auth/providers", "GET", null, null);
        String provBody = readBody(prov);
        check(prov.getResponseCode() == 200 && provBody.contains("\"totp2fa\":true") && provBody.contains("\"minLength\":10") && provBody.contains("\"magicCode\":false"), "GET /inkframe/auth/providers advertises PBKDF2 policy, TOTP 2FA & hides unconfigured magic codes");

        HttpURLConnection fakeSso = postAuth(base + "/inkframe/auth/sso", null, "provider=google&email=spoof@gmail.com&name=Spoof");
        check(fakeSso.getResponseCode() == 403, "POST /inkframe/auth/sso rejects unverified email-spoof SSO (403)");

        HttpURLConnection weakSignup = postAuth(base + "/inkframe/auth/signup", null, "name=Weak+User&email=weak@example.com&password=password123");
        check(weakSignup.getResponseCode() == 400, "POST /inkframe/auth/signup rejects weak/common password (400)");

        String testUserEmail = "priya." + System.currentTimeMillis() + "@example.com";
        String testHandle = "priya_" + (System.currentTimeMillis() % 100000);
        HttpURLConnection signup = postAuth(base + "/inkframe/auth/signup", null, "name=Priya+Sharma&handle=" + testHandle + "&email=" + URLEncoder.encode(testUserEmail, "UTF-8") + "&password=" + URLEncoder.encode("StrongReader!2026", "UTF-8"));
        String signupBody = readBody(signup);
        check(signup.getResponseCode() == 200 && signupBody.contains("\"authenticated\":true") && signupBody.contains("\"plan\":\"free\""), "POST /inkframe/auth/signup creates PBKDF2-310k account on Free plan");
        java.util.regex.Matcher mTok = java.util.regex.Pattern.compile("\"token\":\"([^\"]+)\"").matcher(signupBody);
        check(mTok.find(), "Extracted session token from signup");
        String authToken = mTok.group(1);

        HttpURLConnection meReq = req(base + "/inkframe/auth/me", "GET", "Authorization", "Bearer " + authToken);
        String meBody = readBody(meReq);
        check(meReq.getResponseCode() == 200 && meBody.contains("\"authenticated\":true") && meBody.contains(testUserEmail), "GET /inkframe/auth/me authenticates Bearer token session");

        // TOTP 2FA setup -> enable -> challenge login -> verify
        HttpURLConnection tfaSetup = postAuth(base + "/inkframe/auth/2fa/setup", authToken, "");
        String tfaSetupBody = readBody(tfaSetup);
        java.util.regex.Matcher mSec = java.util.regex.Pattern.compile("\"secret\":\"([A-Z2-7]+)\"").matcher(tfaSetupBody);
        check(tfaSetup.getResponseCode() == 200 && mSec.find(), "POST /inkframe/auth/2fa/setup issues Base32 TOTP secret");
        String secret = mSec.group(1);
        long nowStep = System.currentTimeMillis() / 30_000L;
        String codeNow = computeTotp(secret, nowStep);
        HttpURLConnection tfaEnable = postAuth(base + "/inkframe/auth/2fa/enable", authToken, "code=" + codeNow);
        String tfaEnableBody = readBody(tfaEnable);
        check(tfaEnable.getResponseCode() == 200 && tfaEnableBody.contains("\"enabled\":true") && tfaEnableBody.contains("INKF-"), "POST /inkframe/auth/2fa/enable verifies RFC 6238 code & issues recovery codes");

        HttpURLConnection login2fa = postAuth(base + "/inkframe/auth/login", null, "identifier=" + URLEncoder.encode(testUserEmail, "UTF-8") + "&password=" + URLEncoder.encode("StrongReader!2026", "UTF-8"));
        String login2faBody = readBody(login2fa);
        java.util.regex.Matcher mChal = java.util.regex.Pattern.compile("\"challengeToken\":\"([^\"]+)\"").matcher(login2faBody);
        check(login2fa.getResponseCode() == 200 && login2faBody.contains("\"requires2fa\":true") && mChal.find(), "POST /inkframe/auth/login returns requires2fa challengeToken when 2FA enabled");
        String chalTok = mChal.group(1);

        String codeNext = computeTotp(secret, nowStep + 1);
        HttpURLConnection ver2fa = postAuth(base + "/inkframe/auth/2fa/verify", null, "challengeToken=" + chalTok + "&code=" + codeNext);
        String ver2faBody = readBody(ver2fa);
        check(ver2fa.getResponseCode() == 200 && ver2faBody.contains("\"authenticated\":true"), "POST /inkframe/auth/2fa/verify issues rotated session on valid TOTP code");

        // Billing Plans — NO lifetime offer, reject lifetime checkout
        HttpURLConnection plansReq = req(base + "/inkframe/billing/plans?region=IN", "GET", null, null);
        String plansBody = readBody(plansReq);
        check(plansReq.getResponseCode() == 200 && plansBody.contains("\"plus\"") && plansBody.contains("\"atelier\"") && !plansBody.toLowerCase().contains("lifetime"), "GET /inkframe/billing/plans returns recurring Free/Plus/Atelier with zero lifetime offer");

        HttpURLConnection lifeRej = postAuth(base + "/inkframe/billing/checkout", authToken, "plan=plus&cycle=lifetime&region=IN");
        check(lifeRej.getResponseCode() == 400, "POST /inkframe/billing/checkout rejects lifetime cycle (400)");

        // Free user hits 402 SYNC_LIMIT_REACHED on sync #4
        for (int i = 1; i <= 3; i++) {
            HttpURLConnection sq = postAuth(base + "/inkframe/ereader/queue", authToken, "title=Quota+Book+" + i + "&sourceUrl=https%3A%2F%2Fwww.gutenberg.org%2Febooks%2F" + (1000 + i) + ".epub3.images");
            check(sq.getResponseCode() == 200, "Free user wireless sync #" + i + " allowed (200)");
            readBody(sq);
        }
        HttpURLConnection sq4 = postAuth(base + "/inkframe/ereader/queue", authToken, "title=Quota+Book+4&sourceUrl=https%3A%2F%2Fwww.gutenberg.org%2Febooks%2F1004.epub3.images");
        check(sq4.getResponseCode() == 402 && readBody(sq4).contains("SYNC_LIMIT_REACHED"), "Free user wireless sync #4 blocked with 402 SYNC_LIMIT_REACHED");

        // Student verify + Checkout Plus Annual + Cancel + Resume
        HttpURLConnection stuBad = postAuth(base + "/inkframe/billing/student-verify", authToken, "email=notstudent@gmail.com");
        check(stuBad.getResponseCode() == 400, "Student verification rejects non-academic email (400)");
        HttpURLConnection stuOk = postAuth(base + "/inkframe/billing/student-verify", authToken, "email=priya@iitb.ac.in");
        check(stuOk.getResponseCode() == 200 && readBody(stuOk).contains("\"studentVerified\":true"), "Student verification accepts .ac.in academic email");

        HttpURLConnection co = postAuth(base + "/inkframe/billing/checkout", authToken, "plan=plus&cycle=annual&region=IN");
        String coBody = readBody(co);
        check(co.getResponseCode() == 200 && coBody.contains("\"unlimitedSync\":true") && coBody.contains("INV-") && coBody.contains("599"), "Recurring Plus Annual checkout creates invoice with 50% student rate (₹599)");

        HttpURLConnection can = postAuth(base + "/inkframe/billing/cancel", authToken, "");
        check(can.getResponseCode() == 200 && readBody(can).contains("\"cancelAtPeriodEnd\":true"), "POST /inkframe/billing/cancel schedules end-of-period cancel");
        HttpURLConnection resm = postAuth(base + "/inkframe/billing/resume", authToken, "");
        check(resm.getResponseCode() == 200 && readBody(resm).contains("\"cancelAtPeriodEnd\":false"), "POST /inkframe/billing/resume restores renewal");

        // Webhook HMAC rejection
        HttpURLConnection badWh = postAuth(base + "/inkframe/webhooks/razorpay", null, "{}");
        check(badWh.getResponseCode() == 401, "POST /inkframe/webhooks/razorpay rejects unsigned webhook (401)");

        // Password change rotates session token & revokes old token
        HttpURLConnection pwChg = postAuth(base + "/inkframe/auth/password", authToken, "currentPassword=" + URLEncoder.encode("StrongReader!2026", "UTF-8") + "&newPassword=" + URLEncoder.encode("EvenBetter!2027#", "UTF-8"));
        String pwChgBody = readBody(pwChg);
        java.util.regex.Matcher mNewTok = java.util.regex.Pattern.compile("\"token\":\"([^\"]+)\"").matcher(pwChgBody);
        check(pwChg.getResponseCode() == 200 && mNewTok.find(), "POST /inkframe/auth/password updates password & rotates session token");
        String rotatedTok = mNewTok.group(1);

        HttpURLConnection oldAfter = req(base + "/inkframe/auth/me", "GET", "Authorization", "Bearer " + authToken);
        check(oldAfter.getResponseCode() == 200 && readBody(oldAfter).contains("\"authenticated\":false"), "Old token revoked after password change");

        // Logout & verify revoked
        HttpURLConnection logoutReq = postAuth(base + "/inkframe/auth/logout", rotatedTok, "");
        check(logoutReq.getResponseCode() == 200 && readBody(logoutReq).contains("\"loggedOut\":true"), "POST /inkframe/auth/logout revokes rotated session cleanly");

        HttpURLConnection meAfter = req(base + "/inkframe/auth/me", "GET", "Authorization", "Bearer " + rotatedTok);
        check(meAfter.getResponseCode() == 200 && readBody(meAfter).contains("\"authenticated\":false"), "GET /inkframe/auth/me rejects revoked session token");

        // Brute-force rate-limit lockout (5 failures -> 429)
        String lockEmail = "lockout." + System.currentTimeMillis() + "@example.com";
        for (int i = 0; i < 5; i++) {
            HttpURLConnection bf = postAuth(base + "/inkframe/auth/login", null, "identifier=" + lockEmail + "&password=WrongPass123!");
            check(bf.getResponseCode() == 401, "Failed login attempt #" + (i + 1) + " returns 401");
        }
        HttpURLConnection locked = postAuth(base + "/inkframe/auth/login", null, "identifier=" + lockEmail + "&password=WrongPass123!");
        check(locked.getResponseCode() == 429 && locked.getHeaderField("Retry-After") != null, "6th login attempt triggers 429 brute-force lockout with Retry-After");

        System.out.println("ALL_SERVER_SMOKE_TESTS_PASSED=" + passed);
    }
}
