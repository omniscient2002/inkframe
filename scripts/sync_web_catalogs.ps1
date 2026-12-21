# Generates web/data/catalogs.js directly from Inkframe's verified Kotlin catalogs
# so Android and Web share one single source of truth with zero drift.
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$ktDir = Join-Path $root "app\src\main\java\dev\inkframe"
$outDir = Join-Path $root "web\data"
New-Item -ItemType Directory -Force -Path $outDir | Out-Null

function Extract-ListBlock([string]$src, [string]$anchor) {
    $idx = $src.IndexOf($anchor)
    if ($idx -lt 0) { throw "Anchor not found: $anchor" }
    $start = $src.IndexOf("listOf(", $idx)
    if ($start -lt 0) { throw "listOf not found after $anchor" }
    $depth = 0
    $inStr = $false
    $esc = $false
    for ($i = $start + 6; $i -lt $src.Length; $i++) {
        $ch = $src[$i]
        if ($inStr) {
            if ($esc) { $esc = $false }
            elseif ($ch -eq '\') { $esc = $true }
            elseif ($ch -eq '"') { $inStr = $false }
        } else {
            if ($ch -eq '"') { $inStr = $true }
            elseif ($ch -eq '(') { $depth++ }
            elseif ($ch -eq ')') {
                $depth--
                if ($depth -eq 0) { return $src.Substring($start, $i - $start + 1) }
            }
        }
    }
    throw "Unclosed listOf for $anchor"
}

function Extract-Calls([string]$block, [string]$ctor) {
    $out = @()
    $pos = 0
    while ($true) {
        $idx = $block.IndexOf("$ctor(", $pos)
        if ($idx -lt 0) { break }
        $depth = 0; $inStr = $false; $esc = $false
        $start = $idx + $ctor.Length
        for ($i = $start; $i -lt $block.Length; $i++) {
            $ch = $block[$i]
            if ($inStr) {
                if ($esc) { $esc = $false }
                elseif ($ch -eq '\') { $esc = $true }
                elseif ($ch -eq '"') { $inStr = $false }
            } else {
                if ($ch -eq '"') { $inStr = $true }
                elseif ($ch -eq '(') { $depth++ }
                elseif ($ch -eq ')') {
                    $depth--
                    if ($depth -eq 0) {
                        $out += $block.Substring($start + 1, $i - $start - 1)
                        $pos = $i + 1
                        break
                    }
                }
            }
        }
    }
    return $out
}

function Parse-NamedArgs([string]$body) {
    $m = @{}
    $rx = [regex]'(\w+)\s*=\s*"((?:[^"\\]|\\.)*)"|(\w+)\s*=\s*([0-9_]+L?)'
    foreach ($hit in $rx.Matches($body)) {
        if ($hit.Groups[1].Success) {
            $m[$hit.Groups[1].Value] = $hit.Groups[2].Value -replace '\\"','"'
        } else {
            $val = ($hit.Groups[4].Value -replace '_','').TrimEnd('L')
            $m[$hit.Groups[3].Value] = [long]$val
        }
    }
    return $m
}

function Parse-PositionalStrings([string]$body) {
    $vals = @()
    $rx = [regex]'"((?:[^"\\]|\\.)*)"'
    foreach ($hit in $rx.Matches($body)) {
        $vals += ($hit.Groups[1].Value -replace '\\"','"')
    }
    return $vals
}

# 1. Free Books (30) & Comics (20)
$flKt = Get-Content (Join-Path $ktDir "FreeLibraryCatalog.kt") -Raw -Encoding UTF8
$freeBooks = @()
foreach ($b in Extract-Calls (Extract-ListBlock $flKt "val featuredBooks") "FreeBookItem") {
    $a = Parse-NamedArgs $b
    $freeBooks += [ordered]@{
        id = $a["id"]; title = $a["title"]; author = $a["author"]; genre = $a["genre"]
        description = $a["description"]; epubUrl = $a["epubUrl"]; coverUrl = $a["coverUrl"]
        sizeBytes = if ($a.ContainsKey("sizeBytes")) { $a["sizeBytes"] } else { 0 }
        licenseLabel = if ($a.ContainsKey("licenseLabel")) { $a["licenseLabel"] } else { "Public Domain" }
    }
}
$freeComics = @()
foreach ($c in Extract-Calls (Extract-ListBlock $flKt "val featuredComics") "FreeComicItem") {
    $a = Parse-NamedArgs $c
    $freeComics += [ordered]@{
        id = $a["id"]; title = $a["title"]; creator = $a["creator"]; year = $a["year"]
        genre = $a["genre"]; format = $a["format"]; sizeBytes = $a["sizeBytes"]
        downloadUrl = $a["downloadUrl"]; coverUrl = $a["coverUrl"]; description = $a["description"]
        licenseLabel = if ($a.ContainsKey("licenseLabel")) { $a["licenseLabel"] } else { "Public Domain" }
    }
}

# 2. Free Audiobooks (27)
$faKt = Get-Content (Join-Path $ktDir "FreeAudiobookCatalog.kt") -Raw -Encoding UTF8
$freeAudiobooks = @()
foreach ($ab in Extract-Calls (Extract-ListBlock $faKt "val featured") "FreeAudiobook") {
    $a = Parse-NamedArgs $ab
    $freeAudiobooks += [ordered]@{
        id = $a["id"]; title = $a["title"]; author = $a["author"]
        durationLabel = $a["durationLabel"]; durationSeconds = $a["durationSeconds"]
        sectionsCount = $a["sectionsCount"]; rssUrl = $a["rssUrl"]
        genre = $a["genre"]; description = $a["description"]
    }
}

# 3. Podcasts (102+)
$podKt = Get-Content (Join-Path $ktDir "PodcastIndexClient.kt") -Raw -Encoding UTF8
$podcasts = @()
foreach ($p in Extract-Calls (Extract-ListBlock $podKt "val curatedCatalog") "DiscoveredPodcast") {
    $s = Parse-PositionalStrings $p
    if ($s.Count -ge 6) {
        $podcasts += [ordered]@{
            feedUrl = $s[0]; title = $s[1]; author = $s[2]; description = $s[3]
            imageUrl = $s[4]; category = $s[5]
            language = if ($s.Count -ge 7) { $s[6] } else { "en" }
            websiteUrl = if ($s.Count -ge 8) { $s[7] } else { "" }
        }
    }
}

# 4. Live Radio (81)
$radKt = Get-Content (Join-Path $ktDir "RadioEngine.kt") -Raw -Encoding UTF8
$radios = @()
foreach ($r in Extract-Calls (Extract-ListBlock $radKt "val curatedStations") "RadioStation") {
    $s = Parse-PositionalStrings $r
    if ($s.Count -ge 5) {
        $radios += [ordered]@{
            id = $s[0]; name = $s[1]; streamUrl = $s[2]; genre = $s[3]; country = $s[4]
            imageUrl = if ($s.Count -ge 6) { $s[5] } else { "" }
            tagline = if ($s.Count -ge 7) { $s[6] } else { "" }
        }
    }
}

# 5. Essential Daily Reading Feeds (68)
$feedKt = Get-Content (Join-Path $ktDir "DailyReadingEngine.kt") -Raw -Encoding UTF8
$feeds = @()
$seenFeeds = @{}
foreach ($anchor in @("val preloadedSources", "val optionalDirectory")) {
    $defaultPreloaded = ($anchor -eq "val preloadedSources")
    foreach ($blk in Extract-Calls (Extract-ListBlock $feedKt $anchor) "EssentialFeedPreset") {
        $pillarMatch = [regex]::Match($blk, 'FeedPillar\.(\w+)')
        $pillar = if ($pillarMatch.Success) { $pillarMatch.Groups[1].Value.ToLowerInvariant() } else { "world" }
        $policyMatch = [regex]::Match($blk, 'FeedContentPolicy\.(\w+)')
        $policy = if ($policyMatch.Success -and $policyMatch.Groups[1].Value -eq "OPEN_FULL_TEXT") { "open_full_text" } else { "publisher_excerpt" }
        $weightMatch = [regex]::Match($blk, 'qualityWeight\s*=\s*([0-9]+(?:\.[0-9]+)?)')
        $minMatch = [regex]::Match($blk, 'typicalReadMinutes\s*=\s*([0-9]+)')
        $a = Parse-NamedArgs $blk
        if ($a["feedUrl"]) {
            $t = $a["title"]; $u = $a["feedUrl"]; $site = $a["siteUrl"]; $note = $a["licenseNote"]
            $weight = if ($weightMatch.Success) { [double]$weightMatch.Groups[1].Value } else { 1.0 }
            $readMin = if ($minMatch.Success) { [int]$minMatch.Groups[1].Value } else { 5 }
        } else {
            $s = Parse-PositionalStrings $blk
            if ($s.Count -lt 3) { continue }
            $t = $s[0]; $u = $s[1]; $site = $s[2]; $note = if ($s.Count -ge 4) { $s[3] } else { "" }
            $tailMatch = [regex]::Match($blk, ',\s*([0-9]+(?:\.[0-9]+)?)\s*,\s*([0-9]+)\s*,\s*(true|false)\s*$')
            $weight = if ($tailMatch.Success) { [double]$tailMatch.Groups[1].Value } else { 1.0 }
            $readMin = if ($tailMatch.Success) { [int]$tailMatch.Groups[2].Value } else { 5 }
        }
        if (-not $seenFeeds.ContainsKey($u)) {
            $seenFeeds[$u] = $true
            $feeds += [ordered]@{
                title = $t
                feedUrl = $u
                siteUrl = $site
                pillar = $pillar
                contentPolicy = $policy
                licenseNote = $note
                qualityWeight = $weight
                typicalReadMinutes = $readMin
                preloadedByDefault = $defaultPreloaded
            }
        }
    }
}

# 6. Digital Bookstore Curated Flagship Titles (36)
$bsKt = Get-Content (Join-Path $ktDir "BookstoreCatalog.kt") -Raw -Encoding UTF8
$storeTitles = @()
foreach ($blk in Extract-Calls (Extract-ListBlock $bsKt "val curatedCatalog") "StoreTitle") {
    $fmtMatch = [regex]::Match($blk, 'StoreFormat\.(\w+)')
    $fmt = if ($fmtMatch.Success) { $fmtMatch.Groups[1].Value.ToLowerInvariant() } else { "book" }
    $a = Parse-NamedArgs $blk
    $storeTitles += [ordered]@{
        id = $a["id"]; title = $a["title"]; author = $a["author"]; format = $fmt
        category = $a["category"]; description = $a["description"]; coverUrl = $a["coverUrl"]
        priceLabel = $a["priceLabel"]; ratingLabel = $a["ratingLabel"]; isbn = $a["isbn"]
        publisher = $a["publisher"]; releaseYear = $a["releaseYear"]
    }
}

$payload = [ordered]@{
    generatedAt = (Get-Date -Format "o")
    freeBooks = $freeBooks
    freeComics = $freeComics
    freeAudiobooks = $freeAudiobooks
    podcasts = $podcasts
    radios = $radios
    feeds = $feeds
    storeTitles = $storeTitles
}

$json = $payload | ConvertTo-Json -Depth 6 -Compress
$js = "// AUTO-GENERATED by scripts/sync_web_catalogs.ps1 from Android Kotlin sources — single source of truth.`nexport const CATALOGS = $json;`n"
$outFile = Join-Path $outDir "catalogs.js"
[System.IO.File]::WriteAllText($outFile, $js, (New-Object System.Text.UTF8Encoding($false)))

Write-Output ("SYNCED_CLEAN: books=" + $freeBooks.Count + " comics=" + $freeComics.Count + " audiobooks=" + $freeAudiobooks.Count + " podcasts=" + $podcasts.Count + " radios=" + $radios.Count + " feeds=" + $feeds.Count + " store=" + $storeTitles.Count + " sizeKB=" + [Math]::Round($js.Length / 1024.0, 1))
