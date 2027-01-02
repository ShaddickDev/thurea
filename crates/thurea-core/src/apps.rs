//! Is an installed Android app an adult (porn) app? Thurea hides those on every phone, wherever
//! they came from (an APK, an app store, a computer).
//!
//! The evidence is what the app calls itself: its name on the home screen, and its package name,
//! which is usually its maker's site backwards ("com.pornhub.app" is pornhub.com, on the blocklist).

use crate::matcher::DomainSet;
use crate::words::{self, Kind};
use std::sync::OnceLock;

/// Adult app stores, games and sites whose names have no porn word in them. Whole words only.
const BRANDS: &str = "nutaku|mikandi|f95zone|erolabs|fakku|literotica|faphouse|fapello|adultfriendfinder|bongacams|camsoda|livejasmin|myfreecams|jerkmate|adultwork";
/// Porn as a search, but also the name of ordinary apps (an Arsenal fan is a gooner).
const NAMES: &str = "joi|jois|cei|gooner|gooners";

fn sites() -> &'static DomainSet {
    static S: OnceLock<DomainSet> = OnceLock::new();
    S.get_or_init(|| DomainSet::new(crate::policy::default_blocklist()))
}

fn words_of(text: &str) -> impl Iterator<Item = &str> {
    text.split(|c: char| !c.is_alphanumeric()).filter(|w| !w.is_empty())
}

fn listed(list: &str, word: &str) -> bool {
    list.split('|').any(|x| x.eq_ignore_ascii_case(word))
}

/// `labels`: every name the app shows. `services`: an adult's phone, where escort and massage
/// names pass, as they do in searches.
pub fn is_adult(package: &str, labels: &[String], services: bool) -> bool {
    let package = package.to_ascii_lowercase();
    if words_of(&package).any(|w| listed(BRANDS, w) || words::porn_inside(w)) {
        return true;
    }
    // "com.pornhub.app" → pornhub.com, "uk.co.example.app" → example.co.uk
    let parts: Vec<&str> = package.split('.').collect();
    if (2..=parts.len().min(4)).any(|n| sites().is_blocked(&parts[..n].iter().rev().copied().collect::<Vec<_>>().join("."))) {
        return true;
    }
    labels.iter().any(|l| {
        if words_of(l).any(|w| listed(BRANDS, w)) {
            return true;
        }
        let kept: Vec<&str> = l.split_whitespace().filter(|w| !listed(NAMES, w.trim_matches(|c: char| !c.is_alphanumeric()))).collect();
        words::classify(&kept.join(" "), services) == Kind::Porn
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn adult(package: &str, label: &str) -> bool {
        is_adult(package, &[label.to_string()], true)
    }

    #[test]
    fn adult_apps() {
        for (p, l) in [
            ("com.pornhub.app", "PH"), ("com.app.x", "Pornhub"), ("com.xvideos.app", "Videos"), ("com.xhamster.android", "xH"),
            ("com.mikandi.vending", "App store"), ("com.nutaku.game", "Game"), ("org.a.b", "Nutaku Store"),
            ("eu.kanade.tachiyomi.extension.all.nhentai", "Tachiyomi: NHentai"), ("com.a.b", "Hentai Reader"),
            ("com.a.b", "P0rn Tube"), ("com.a.b", "Ｐｏｒｎ"), ("com.a.b", "Sexy Girls Live"), ("com.a.b", "XXX Videos"),
            ("com.sexeducation", "Sex Education"), ("com.dickssportinggoods.android", "DICK'S Sporting Goods"),
            ("com.a.b", "Порно видео"), ("com.freepornplayer", "Player"), ("com.onlyfans.app", "OF"), ("com.a.b", "Escort Porn"),
        ] {
            assert!(adult(p, l), "{p} {l}");
        }
    }

    #[test]
    fn any_of_its_names_counts() {
        assert!(is_adult("com.a.b", &["Calculator".into(), "Porn Tube".into()], true));
    }

    #[test]
    fn ordinary_apps_are_left_alone() {
        for (p, l) in [
            ("com.whatsapp", "WhatsApp"), ("org.telegram.messenger", "Telegram"), ("com.twitter.android", "X"),
            ("com.reddit.frontpage", "Reddit"), ("com.discord", "Discord"), ("tv.twitch.android.app", "Twitch"),
            ("com.tumblr", "Tumblr"), ("com.snapchat.android", "Snapchat"), ("com.vkontakte.android", "VK"),
            ("org.videolan.vlc", "VLC"), ("com.termux", "Termux"), ("org.schabi.newpipe", "NewPipe"),
            ("com.github.libretube", "LibreTube"), ("app.revanced.android.youtube", "YouTube ReVanced"),
            ("com.epicgames.fortnite", "Fortnite"), ("com.spotify.music", "Spotify"), ("org.fdroid.fdroid", "F-Droid"),
            ("com.aurora.store", "Aurora Store"), ("com.x8bit.bitwarden", "Bitwarden"), ("com.popcornflix", "Popcornflix"),
            ("com.arsenal.fans", "Gooner News"), ("com.joi.app", "JOI"), ("com.xxx.demo", "Demo"),
            ("com.dicksmith", "Dick Smith"), ("com.unixporn.wall", "UnixPorn Wallpapers"),
            ("com.massage.booking", "Massage Near Me"), ("com.analytics.app", "Analytics"), ("com.escort.live", "Escort Live Radar"),
            ("com.cumulus.weather", "Cumulus"), ("eu.kanade.tachiyomi", "Tachiyomi"), ("com.essex.bus", "Essex Bus"),
            ("com.flo.health", "Flo Period Tracker"), ("com.tinder", "Tinder"), ("com.grindrapp.android", "Grindr"),
            ("com.cocktail.recipes", "Cocktail Recipes"), ("com.transport.news", "Sport News"), ("android", ""), ("", ""),
        ] {
            assert!(!adult(p, l), "{p} {l}");
        }
    }
}
