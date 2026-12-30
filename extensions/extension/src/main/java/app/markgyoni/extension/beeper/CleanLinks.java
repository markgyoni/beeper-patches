package app.markgyoni.extension.beeper;

import android.util.Log;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import app.markgyoni.extension.beeper.settings.Settings;

/**
 * Removes tracking parameters from links. The "Clean links" patch calls this when the app makes the links of
 * a message, and when it opens a link.
 */
@SuppressWarnings("unused")
public final class CleanLinks {
    /** Must be the same as SETTING_KEY in CleanLinksPatch.kt. */
    private static final String SETTING_KEY = "clean_links";

    /** Only used for tracking, on every site. */
    private static final Set<String> EVERYWHERE = set("fbclid", "gclid", "gclsrc", "gbraid", "wbraid", "dclid",
            "msclkid", "yclid", "twclid", "ttclid", "igsh", "igshid", "mibextid", "mc_cid", "mc_eid", "_hsenc",
            "_hsmi", "mkt_tok", "vero_id", "oly_anon_id", "oly_enc_id");

    // These names can have a function on other sites, so they are removed only on the site that tracks with them.
    // "t" is not removed on YouTube, because it is the start time of the video.
    private static final Set<String> YOUTUBE = set("si", "pp", "feature");
    private static final Set<String> SPOTIFY = set("si");
    private static final Set<String> X = set("s", "t", "ref_src", "ref_url");
    private static final Set<String> TIKTOK = set("_t", "_r", "is_from_webapp", "sender_device", "is_copy_url");
    private static final Set<String> REDDIT = set("share_id", "rdt");
    private static final Set<String> LINKEDIN = set("trk", "trackingid", "lipi", "rcm");
    private static final Set<String> FACEBOOK = set("rdid", "__tn__");

    private CleanLinks() {
    }

    /** Called by the patched app code. Returns the same link if there is nothing to remove. */
    public static String clean(String url) {
        try {
            return url != null && Settings.isEnabled(SETTING_KEY) ? removeTracking(url) : url;
        } catch (Throwable throwable) {
            Log.e("MorpheCleanLinks", "Could not clean a link", throwable);
            return url;
        }
    }

    static String removeTracking(String url) {
        int query = url.indexOf('?');
        int scheme = url.indexOf("://");
        if (query < 0 || scheme < 0 || scheme > query
                || !url.substring(0, scheme).toLowerCase(Locale.ROOT).matches("https?")) {
            return url;
        }
        int fragment = url.indexOf('#');
        if (fragment >= 0 && fragment < query) {
            return url;
        }
        int end = fragment < 0 ? url.length() : fragment;
        Set<String> siteNames = siteNames(host(url, scheme + 3, query));

        StringBuilder kept = new StringBuilder();
        boolean removed = false;
        for (String parameter : url.substring(query + 1, end).split("&", -1)) {
            int equals = parameter.indexOf('=');
            String name = (equals < 0 ? parameter : parameter.substring(0, equals)).toLowerCase(Locale.ROOT);
            if (name.startsWith("utm_") || EVERYWHERE.contains(name) || siteNames.contains(name)) {
                removed = true;
                continue;
            }
            kept.append(kept.length() == 0 ? '?' : '&').append(parameter);
        }
        return removed ? url.substring(0, query) + kept + url.substring(end) : url;
    }

    private static String host(String url, int start, int query) {
        int slash = url.indexOf('/', start);
        String host = url.substring(start, slash >= 0 && slash < query ? slash : query);
        host = host.substring(host.lastIndexOf('@') + 1);
        int port = host.indexOf(':');
        return (port < 0 ? host : host.substring(0, port)).toLowerCase(Locale.ROOT);
    }

    private static Set<String> siteNames(String host) {
        if (isSite(host, "youtube.com") || isSite(host, "youtu.be")) return YOUTUBE;
        if (isSite(host, "spotify.com")) return SPOTIFY;
        if (isSite(host, "x.com") || isSite(host, "twitter.com")) return X;
        if (isSite(host, "tiktok.com")) return TIKTOK;
        if (isSite(host, "reddit.com")) return REDDIT;
        if (isSite(host, "linkedin.com")) return LINKEDIN;
        if (isSite(host, "facebook.com")) return FACEBOOK;
        return new HashSet<>();
    }

    private static boolean isSite(String host, String site) {
        return host.equals(site) || host.endsWith("." + site);
    }

    private static Set<String> set(String... names) {
        return new HashSet<>(Arrays.asList(names));
    }
}
