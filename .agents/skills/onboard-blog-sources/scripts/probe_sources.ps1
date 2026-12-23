param(
    [Parameter(Mandatory = $true)]
    [string]$Urls,

    [ValidateSet("AUTO", "BLOGGER_ATOM", "WORDPRESS_COM_API", "WORDPRESS_API", "WAYBACK_CDX")]
    [string]$Method = "AUTO",

    [string]$WaybackTo = "",

    [Parameter(Mandatory = $true)]
    [string]$Output
)

$ErrorActionPreference = "Stop"

function Invoke-CurlWithRetry {
    param(
        [string]$Url,
        [int]$MaxTime = 25,
        [int]$MaxRetries = 2
    )
    for ($attempt = 0; $attempt -le $MaxRetries; $attempt++) {
        $raw = curl.exe -sSL --max-time $MaxTime -A "azblog-source-probe/1.0" -w "`n__HTTP_CODE__%{http_code}" $Url 2>$null
        $text = ($raw -join "`n")
        $code = "000"
        $body = $text
        if ($text -match '(?s)^(.*)\n__HTTP_CODE__(\d{3})\s*$') {
            $body = $Matches[1]
            $code = $Matches[2]
        }
        if ($code -eq "429" -or $code -eq "503" -or $code -eq "502" -or $code -eq "000") {
            if ($attempt -lt $MaxRetries) {
                $delayMs = [int](1500 * [Math]::Pow(2, $attempt))
                Write-Error "Transient HTTP $code for $Url, retrying after ${delayMs}ms..." -ErrorAction Continue
                Start-Sleep -Milliseconds $delayMs
                continue
            }
        }
        return [pscustomobject]@{
            HttpCode = [int]$code
            Body     = $body
        }
    }
}

function Probe-Wayback {
    param(
        [string]$HostName,
        [string]$OriginalUrl,
        [string]$WaybackToCutoff,
        [string]$NotePrefix = ""
    )
    Start-Sleep -Milliseconds 1200
    $toParam = if ($WaybackToCutoff -and $WaybackToCutoff.Trim().Length -gt 0) {
        "&to=" + [uri]::EscapeDataString($WaybackToCutoff.Trim())
    } else {
        ""
    }

    $htmlCdxUrl = "https://web.archive.org/cdx/search/cdx?url=" +
        [uri]::EscapeDataString("$HostName/*") +
        "&output=json&fl=timestamp,original&filter=statuscode:200&filter=mimetype:text/html" +
        "&filter=" + [uri]::EscapeDataString('!original:.*\?.*') +
        $toParam + "&collapse=urlkey&limit=1000"

    $htmlResp = Invoke-CurlWithRetry -Url $htmlCdxUrl -MaxTime 30 -MaxRetries 2
    $rawHtmlCount = $null
    $approxPostCount = $null
    $status = "OK"
    $notes = @()
    if ($NotePrefix) { $notes += $NotePrefix }

    if ($htmlResp.HttpCode -eq 200 -and $htmlResp.Body.Trim().StartsWith("[")) {
        try {
            $rows = $htmlResp.Body | ConvertFrom-Json
            $urls = @($rows | Select-Object -Skip 1 | ForEach-Object { $_[1] })
            $rawHtmlCount = $urls.Count
            $posts = @($urls | Where-Object {
                $_ -notmatch '/(tag|category|page|feed|feeds|wp-|author|comments|search|p|xmlrpc|osd\.xml|amp)/' -and
                $_ -match '(/[0-9]{4}/[0-9]{2}/.+)'
            })
            $approxPostCount = $posts.Count
        } catch {
            $status = "WAYBACK_PARSE_ERROR"
            $notes += "Failed parsing HTML CDX JSON"
        }
    } elseif ($htmlResp.Body -match "Temporarily Offline" -or $htmlResp.HttpCode -eq 503 -or $htmlResp.HttpCode -eq 0) {
        $status = "IA_TEMPORARILY_OFFLINE"
        $notes += "Archive.org CDX HTTP $($htmlResp.HttpCode) (temporarily offline/timeout)"
    } else {
        $status = "WAYBACK_HTTP_$($htmlResp.HttpCode)"
        $notes += "Unexpected Wayback HTML CDX HTTP $($htmlResp.HttpCode)"
    }

    # Probe archived Atom/RSS feed captures
    Start-Sleep -Milliseconds 1200
    $feedTarget = if ($HostName -match '\.blogspot\.') { "$HostName/feeds/posts/default" } else { "$HostName/feed/" }
    $feedCdxUrl = "https://web.archive.org/cdx/search/cdx?url=" +
        [uri]::EscapeDataString($feedTarget) +
        "&output=json&fl=timestamp,original&filter=statuscode:200" +
        $toParam + "&collapse=digest&limit=120"

    $feedResp = Invoke-CurlWithRetry -Url $feedCdxUrl -MaxTime 25 -MaxRetries 1
    $archivedFeedCaptures = $null
    if ($feedResp.HttpCode -eq 200 -and $feedResp.Body.Trim().StartsWith("[")) {
        try {
            $feedRows = $feedResp.Body | ConvertFrom-Json
            $archivedFeedCaptures = [Math]::Max(0, $feedRows.Count - 1)
        } catch {
            $archivedFeedCaptures = 0
        }
    } elseif ($feedResp.Body -match "Temporarily Offline" -or $feedResp.HttpCode -eq 503 -or $feedResp.HttpCode -eq 0) {
        $notes += "Feed CDX temporarily offline"
    }

    return [pscustomobject]@{
        url                  = $OriginalUrl
        host                 = $HostName
        detectedMethod       = "WAYBACK_CDX"
        status               = $status
        exactPosts           = $null
        approxPosts          = $approxPostCount
        rawHtmlUrls          = $rawHtmlCount
        archivedFeedCaptures = $archivedFeedCaptures
        latestPublished      = $null
        blogTitle            = $null
        authorHandle         = $null
        notes                = ($notes -join "; ")
    }
}

$urlList = @($Urls -split '[,\r\n;]+' | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne "" })
$results = @()

foreach ($rawUrl in $urlList) {
    $trimmed = $rawUrl.Trim()
    if (-not $trimmed) { continue }
    $uri = [uri]$trimmed
    $hostName = $uri.Host.ToLowerInvariant()

    $chosen = $Method
    if ($chosen -eq "AUTO") {
        if ($hostName -match '\.blogspot\.') {
            $chosen = "BLOGGER_ATOM"
        } elseif ($hostName -match '\.wordpress\.com$') {
            $chosen = "WORDPRESS_COM_API"
        } else {
            $chosen = "WORDPRESS_API"
        }
    }

    $entry = $null

    if ($chosen -eq "BLOGGER_ATOM") {
        $feedUrl = "https://$hostName/feeds/posts/summary?max-results=1&alt=json"
        $resp = Invoke-CurlWithRetry -Url $feedUrl -MaxTime 20 -MaxRetries 1
        if ($resp.HttpCode -eq 200 -and $resp.Body -match '"openSearch\$totalResults":\{"\$t":"(\d+)"\}') {
            $total = [int]$Matches[1]
            $title = if ($resp.Body -match '"title":\{"type":"text","\$t":"([^"]+)"\}') { $Matches[1] } else { $null }
            $latest = if ($resp.Body -match '"published":\{"\$t":"([^"]+)"\}') { $Matches[1].Substring(0, [Math]::Min(10, $Matches[1].Length)) } else { $null }
            $author = if ($resp.Body -match '"author":\[\{"name":\{"\$t":"([^"]+)"\}') { $Matches[1] } else { $null }
            $entry = [pscustomobject]@{
                url                  = $trimmed
                host                 = $hostName
                detectedMethod       = "BLOGGER_ATOM"
                status               = "LIVE"
                exactPosts           = $total
                approxPosts          = $total
                rawHtmlUrls          = $null
                archivedFeedCaptures = $null
                latestPublished      = $latest
                blogTitle            = $title
                authorHandle         = $author
                notes                = "Exact Blogger feed count"
            }
        } else {
            $entry = Probe-Wayback -HostName $hostName -OriginalUrl $trimmed -WaybackToCutoff $WaybackTo -NotePrefix "Live Blogger feed unavailable (HTTP $($resp.HttpCode)); checked Wayback"
        }
    } elseif ($chosen -eq "WORDPRESS_COM_API") {
        $apiUrl = "https://public-api.wordpress.com/rest/v1.1/sites/$hostName/posts/?number=1"
        $resp = Invoke-CurlWithRetry -Url $apiUrl -MaxTime 20 -MaxRetries 1
        $parsed = $null
        if ($resp.HttpCode -eq 200) {
            try { $parsed = $resp.Body | ConvertFrom-Json } catch { $parsed = $null }
        }
        if ($parsed -and $null -ne $parsed.found -and -not $parsed.error) {
            $latest = $null
            $authorLogin = $null
            $authorName = $null
            if ($parsed.posts -and $parsed.posts.Count -gt 0) {
                $p0 = $parsed.posts[0]
                if ($p0.date) { $latest = $p0.date.Substring(0, [Math]::Min(10, $p0.date.Length)) }
                if ($p0.author) {
                    $authorLogin = $p0.author.login
                    $authorName = $p0.author.name
                }
            }
            $handle = @($authorName, $authorLogin | Where-Object { $_ } | Select-Object -Unique) -join " / "
            $entry = [pscustomobject]@{
                url                  = $trimmed
                host                 = $hostName
                detectedMethod       = "WORDPRESS_COM_API"
                status               = "LIVE"
                exactPosts           = [int]$parsed.found
                approxPosts          = [int]$parsed.found
                rawHtmlUrls          = $null
                archivedFeedCaptures = $null
                latestPublished      = $latest
                blogTitle            = $null
                authorHandle         = $handle
                notes                = "Exact WordPress.com API count"
            }
        } else {
            $errReason = if ($parsed -and $parsed.error) { $parsed.error } else { "HTTP $($resp.HttpCode)" }
            $entry = Probe-Wayback -HostName $hostName -OriginalUrl $trimmed -WaybackToCutoff $WaybackTo -NotePrefix "Live WP.com API unavailable ($errReason); checked Wayback"
        }
    } elseif ($chosen -eq "WORDPRESS_API") {
        $wpUrl = "https://$hostName/wp-json/wp/v2/posts?per_page=1"
        $hdrs = curl.exe -sSIL --max-time 15 -A "azblog-source-probe/1.0" $wpUrl 2>$null
        $hdrText = ($hdrs -join "`n")
        if ($hdrText -match '(?im)^x-wp-total:\s*(\d+)') {
            $total = [int]$Matches[1]
            $entry = [pscustomobject]@{
                url                  = $trimmed
                host                 = $hostName
                detectedMethod       = "WORDPRESS_API"
                status               = "LIVE"
                exactPosts           = $total
                approxPosts          = $total
                rawHtmlUrls          = $null
                archivedFeedCaptures = $null
                latestPublished      = $null
                blogTitle            = $null
                authorHandle         = $null
                notes                = "Exact WP REST X-WP-Total header"
            }
        } else {
            $entry = Probe-Wayback -HostName $hostName -OriginalUrl $trimmed -WaybackToCutoff $WaybackTo -NotePrefix "No live WP REST API; checked Wayback"
        }
    } else {
        $entry = Probe-Wayback -HostName $hostName -OriginalUrl $trimmed -WaybackToCutoff $WaybackTo
    }

    $results += $entry
    $countLabel = if ($null -ne $entry.exactPosts) { "exact=$($entry.exactPosts)" } elseif ($null -ne $entry.approxPosts) { "approx=$($entry.approxPosts) html=$($entry.rawHtmlUrls) feeds=$($entry.archivedFeedCaptures)" } else { "count=?" }
    Write-Host "$($entry.detectedMethod) | $($entry.host) | $($entry.status) | $countLabel | latest=$($entry.latestPublished) | handle=$($entry.authorHandle)"
}

$outDir = Split-Path -Parent $Output
if ($outDir -and -not (Test-Path $outDir)) {
    New-Item -ItemType Directory -Force -Path $outDir | Out-Null
}
$results | ConvertTo-Json -Depth 5 | Out-File -Encoding utf8 $Output
Write-Host "Probe JSON written to: $Output (count=$($results.Count))"
