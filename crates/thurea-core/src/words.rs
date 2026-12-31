//! Is this text a porn search? The same answer as the browser extension's word list
//! (extension/adult-words.js), for text typed into apps where there's no browser in between: X,
//! Grok, Reddit, TikTok and any other app's search or chat box on the phone.
//!
//! * Porn words count on their own ("porn", "pornhub", "nsfw", "sex", "cum"), also inside a longer
//!   word ("pornstar", "hotporn", "hentaihaven"), spaced out ("p o r n", "s e x") or disguised
//!   ("p0rn", "pr0n", "s3x").
//! * SFW compounds pass: Reddit's SFW Porn Network and hashtags (foodporn, unixporn, earthporn).
//! * "sex" and "cum" as their own words always block, including in sex education and cum laude.
//! * Names that contain other words (Moby Dick, naked eye) are taken out first and still pass.
//! * Sexual words that used to need context ("dick", "tits", "naked") now count on their own.
//!   Names that contain them (Moby Dick, blue tits, naked eye) are taken out first and still pass.
//!   Escort still counts only in context, or on a child's device as an adult service.
//! * Escort, massage and hook-up words don't count on an adult's device (`services`); porn does.
//!
//! Every account and mode is the same: an adult's, a child's, and a single adult on their own.
//! The lists are kept in step with adult-words.js (tests on both sides check).

/// What a piece of text is.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    /// A porn search: block it.
    Porn,
    /// An adult topic (sexual health, ...): not porn.
    Topic,
    None,
}

impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Porn => "porn",
            Kind::Topic => "topic",
            Kind::None => "",
        }
    }
}

// Only ever mean porn: one is enough.
const PORN: &str = concat!("porn|porno|porns|pornhub|xvideos|xnxx|xhamster|redtube|youporn|spankbang|xxx|onlyfans|fansly|",
    "milf|nsfw|hentai|rule34|boobs|titties|blowjob|handjob|cumshot|creampie|camgirl|camgirls|",
    "bdsm|femdom|fetish|stripchat|chaturbate|bukkake|gangbang|threesome|deepthroat|",
    "erotic|erotica|upskirt|downblouse|sexting|camsex|webcamsex|playboy|brazzers|bangbros|",
    "joi|jois|cei|gooning|gooner|gooners|",
    // Sexual searches: one is enough, in every app's search.
    "sex|sexy|sexo|sexe|vagina|vaginal|vaginas|penis|penises|bj|bjs|cum|cums|ejaculation|ejaculations|ejaculate|ejaculates|",
    "dildo|dildos|nude|nudes|naked|tits|pussy|fuck|fucking|cock|cocks|dick|dicks|anal|orgasm|masturbation|masturbate|horny");
// Porn only in context.
const PAIR: &str = concat!("sex|sexy|nude|nudes|naked|tits|pussy|fuck|fucking|fucked|cock|cocks|dick|dicks|anal|cum|",
    "escort|escorts|squirt|squirting|jav|nipples|topless|lingerie|thong|hookup|",
    // From obscenity's list in the browser.
    "anus|tit|hooker|hookers|slut|sluts|whore|whores|wank|wanking|twat|cunt|semen|ejaculate|dildo|jizz|orgy|incest");
const HINTS: &str = concat!("big|huge|massive|thick|hard|small|tiny|hairy|shaved|wet|hot|horny|suck|sucks|sucking|",
    "lick|licking|riding|pic|pics|photo|photos|video|videos|vid|vids|gif|gifs|clip|clips|live|cam|cams|",
    "girl|girls|gay|lesbian|teen|teens|amateur|homemade|free");
const TOPIC: &str = concat!("sexual|sexuality|sexually|intercourse|orgasm|orgasms|masturbate|masturbates|masturbation|",
    "masturbating|erection|erections|genital|genitals|vagina|vaginal|penis|clitoris|kink|kinky|horny|stripper|",
    "strippers|striptease|swingers|nudist|nudity|sexdoll|sexdolls|seduce|seductive|seduction|aroused|arousal|",
    "foreplay|condom|condoms");
// Looking for an escort, a massage or a paid hook-up: don't count on an adult's device.
const SERVICES: &str = "escort|escorts|escorting|hookup|hookups|hooker|hookers|massage|massages|masseuse|masseuses|vivastreet";
// "<this>porn" is SFW: Reddit's SFW Porn Network, r/unixporn, #foodporn. One word only.
const SAFE_PORN: &str = concat!("food|earth|unix|city|sky|space|water|fire|village|winter|autumn|weather|botanical|lake|",
    "mushroom|abandoned|architecture|infrastructure|machine|military|rural|road|house|room|design|exposure|",
    "cabin|car|book|map|history|macro|tech|desk|ruin|sea|geology|destruction|aerial|bridge|castle|",
    "desert|forest|garden|glacier|mountain|volcano|storm|cloud|sunset|astro|plant|tree|flower|bird|",
    "interior|furniture|tool|cable|wiring|data|label|typography|album|poster|",
    "retro|rail|train|transit|ship|boat|plane|aviation|bike|knife|pen|keyboard|terminal|code|linux|server|",
    "homelab|network|battlestation|lego|craft|wood|metal|stone|paper|neon|urban|skyline|powerwashing|cleaning|",
    "organizing|quotes|science|coffee|tea|wine|beer|cocktail|bread|cake|pizza|burger|sushi|steak|bbq|cheese|",
    "dessert|breakfast|travel|aurora|galaxy|nebula|planet|rocket|fossil|spreadsheet|music|guitar|",
    "synth|vinyl|productivity");
// Real words and names that only look like porn: towns in France, a rapper.
const SAFE_WORDS: &str = "pornic|pornichet|xxxtentacion";
// Porn wherever they are inside a word, and words that start one.
const STRONG_IN: &str = concat!("pornhub|xvideo|xnxx|xhamster|redtube|youporn|spankbang|onlyfans|fansly|hentai|chaturbate|",
    "stripchat|brazzers|bangbros|rule34|camgirl|camsex|blowjob|handjob|cumshot|creampie|bukkake|gangbang|deepthroat|",
    "vagina|penis|dildo|ejaculat");
const STRONG_START: &str = "xxx|sexvid|sexcam|sextape|sexchat|freesex|livesex|nudepic|nudevid|nsfw";
// Names and ordinary phrases that contain a context word.
const SAFE_PHRASES: &str = concat!("moby dick|dick van dyke|philip k dick|dick tracy|dick whittington|dick turpin|",
    "dick cheney|dick smith|dick francis|spotted dick|blue tit|blue tits|great tit|great tits|",
    "coal tit|coal tits|long tailed tit|tit for tat|pussy willow|pussy cat|pussycat dolls|puss in boots|",
    "cock a doodle doo|cocker spaniel|",
    "weather cock|ford escort|escort mission|naked eye|naked juice|the naked chef|anal gland|anal glands");
// "porn" in other alphabets, anywhere in the text.
const FOREIGN: &str = "порно|порнуха|ポルノ|エロ動画|エロ画像|エロい|無修正|色情|포르노|야동|سكس|إباحي|πορνο|πορνό|पोर्न";
// X and Reddit have no SafeSearch, so more counts there (see `Feed` and adult-words.js):
// these words and phrases, and FEED_IN inside any word;
const FEED_PORN: &str = "nudes|milfs|ecchi|pawg|rule 34|blow job|blow jobs|hand job|hand jobs|cum shot|cum shots|cam girl|cam girls|sex tape|sex tapes|strip tease";
const FEED_IN: &str = "gonewild|realgirls|nsfw";
// a whole search of only these words, with or without hint words ("sex", "big ass");
const SOLO: &str = "sex|sexy|sexo|sexe|nude|naked|tit|tits|titty|pussy|pussies|cock|cocks|dick|dicks|anal|cum|ass|asses|busty|bbw|squirt|squirting|jav|nipple|nipples|topless|lingerie|thong|thongs|escort|escorts|hookup|hookups|slut|sluts|whore|whores|horny|kink|kinky|nudity|nudist|nudists|stripper|strippers|striptease|swingers|masturbating|masturbation|penis|vagina|orgasm|orgasms|only fans";
// and a short search with one of those next to one of these ("naked women").
const FEED_HINTS: &str = "women|woman|leak|leaks|leaked|celeb|celebs|celebrity|celebrities|asian|ebony|latina|18";
const FILLER: &str = "r|u|the|a|best|new|top|hd";
// Countdown-style instruction videos: these words only count together.
const COMBOS: &[(&str, &str)] = &[
    ("asmr", "countdown|countdowns|edging|edge|stroke|stroking|jerk|instruction|instructions|cum|goon"),
    ("countdown|countdowns", "cum|edging|edge|stroke|stroking|jerk|wank|wanking|goon|fap|fapping|instruction|instructions"),
    ("edging", "cum|stroke|stroking|jerk|instruction|instructions|challenge|game"),
    ("jerk", "off|instruction|instructions"),
];

fn list(s: &str) -> impl Iterator<Item = &str> {
    s.split('|')
}
fn has(s: &str, w: &str) -> bool {
    list(s).any(|x| x == w)
}

/// Digits and symbols people put for letters ("p0rn", "d1ck", "$ex").
fn unleet(t: &str) -> String {
    t.chars()
        .map(|c| match c {
            '0' => 'o',
            '1' | '!' => 'i',
            '3' => 'e',
            '4' | '@' => 'a',
            '5' | '$' => 's',
            '7' => 't',
            c => c,
        })
        .collect()
}
/// Runs of one letter as one ("fuuuck" → "fuck").
fn squeeze(t: &str) -> String {
    let mut out = String::with_capacity(t.len());
    for c in t.chars() {
        if !out.ends_with(c) {
            out.push(c);
        }
    }
    out
}
/// Is `tok` the word `w`, stretched ("fuuuck"), with an ordinary ending ("dicks", "fucking")?
fn is_word(tok: &str, w: &str) -> bool {
    let same = |t: &str| t == w || (t.len() > w.len() && squeeze(t) == squeeze(w));
    same(tok) || ["s", "es", "ed", "er", "ers", "ing", "ings", "y", "ies", "z"].iter().any(|e| tok.strip_suffix(e).is_some_and(same))
}
fn in_list(tok: &str, s: &str) -> bool {
    list(s).any(|w| is_word(tok, w))
}
/// "f*ck", "d**k": a word with * for letters becomes the listed word it can only be.
fn unstar(tok: &str) -> String {
    if !tok.contains('*') || !tok.chars().any(char::is_alphabetic) {
        return tok.to_string();
    }
    let fits = |w: &str| w.len() == tok.len() && w.chars().zip(tok.chars()).all(|(a, b)| b == '*' || a == b);
    [PORN, PAIR, TOPIC, "porn|fuck|dick|cock|cunt|pussy|slut|whore|tits|sex"]
        .into_iter()
        .flat_map(list)
        .find(|w| fits(w))
        .map(String::from)
        .unwrap_or_else(|| tok.to_string())
}
fn tokens(text: &str) -> Vec<String> {
    text.to_lowercase()
        .split(|c: char| !(c.is_alphanumeric() || c == '*' || c == '@' || c == '$'))
        .filter(|t| !t.is_empty())
        .map(String::from)
        .collect()
}
fn pornish(t: &str) -> bool {
    let s = squeeze(&unleet(t));
    s.contains("porn") || t.contains("pr0n") || squeeze(t).contains("pr0n")
}

/// Does a word of an app's package name ("freepornplayer") hold porn? Only what is porn wherever
/// it is, so placeholders like "com.xxx.demo" don't count.
pub fn porn_inside(word: &str) -> bool {
    let w = word.to_lowercase();
    if has(SAFE_WORDS, &w) || w.strip_suffix("porn").is_some_and(|pre| has(SAFE_PORN, pre)) {
        return false;
    }
    let u = unleet(&w);
    pornish(&w) || list(STRONG_IN).any(|s| w.contains(s) || u.contains(s))
}

/// Where the text was typed.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Feed {
    /// Any app or site but the two below.
    No,
    /// X or Reddit, the search not finished ("sex" on the way to "sex education").
    Typing,
    /// X or Reddit, the whole search.
    Search,
}

/// Lookalike letters as plain ones: full-width ("ｐｏｒｎ"), mathematical ("𝗽𝗼𝗿𝗻") and, in a word
/// that also has Latin letters, Cyrillic ("pоrn") and accented ones ("pórn"). Characters that can't be seen are dropped.
fn plain(text: &str) -> String {
    let wide: String = text
        .chars()
        .filter(|c| !matches!(*c as u32, 0xAD | 0x200B..=0x200F | 0x2060..=0x2064 | 0xFEFF))
        .map(|c| match c as u32 {
            u @ 0xFF01..=0xFF5E => char::from_u32(u - 0xFEE0).unwrap_or(c),
            u @ 0x1D400..=0x1D6A3 => {
                let i = ((u - 0x1D400) % 52) as u8;
                (if i < 26 { b'A' + i } else { b'a' + i - 26 }) as char
            }
            _ => c,
        })
        .collect();
    wide.split_inclusive(|c: char| !c.is_alphanumeric())
        .map(|w| {
            if !w.chars().any(|c| c.is_ascii_alphabetic()) {
                return w.to_string();
            }
            w.chars()
                .filter(|c| !('\u{300}'..='\u{36f}').contains(c))
                .flat_map(char::to_lowercase)
                .map(|c| match c {
                    'à'..='å' | 'ā' | 'ă' | 'ą' => 'a',
                    'è'..='ë' | 'ē' | 'ė' | 'ę' | 'ě' => 'e',
                    'ì'..='ï' | 'ī' | 'į' | 'ı' => 'i',
                    'ò'..='ö' | 'ø' | 'ō' | 'ő' => 'o',
                    'ù'..='ü' | 'ū' | 'ů' | 'ű' => 'u',
                    'ñ' | 'ń' | 'ň' | 'ɴ' => 'n',
                    'ŕ' | 'ř' => 'r',
                    'ç' | 'ć' | 'č' => 'c',
                    'ś' | 'š' | 'ş' => 's',
                    'ý' | 'ÿ' => 'y',
                    'а' | 'А' => 'a',
                    'е' | 'Е' => 'e',
                    'о' | 'О' => 'o',
                    'р' | 'Р' => 'p',
                    'с' | 'С' => 'c',
                    'х' | 'Х' => 'x',
                    'і' | 'І' => 'i',
                    'ѕ' | 'Ѕ' => 's',
                    c => c,
                })
                .collect()
        })
        .collect()
}

/// More counts on X and Reddit: see FEED_PORN, FEED_IN, SOLO and FEED_HINTS.
fn feed_porn(toks: &[String], feed: Feed) -> bool {
    if feed == Feed::No {
        return false;
    }
    let toks: Vec<String> = toks.iter().map(|t| unleet_word(t)).collect();
    let line = format!(" {} ", toks.join(" "));
    if toks.iter().any(|t| list(FEED_IN).any(|s| t.contains(s))) || list(FEED_PORN).any(|p| line.contains(&format!(" {p} "))) {
        return true;
    }
    if feed == Feed::Typing {
        return false;
    }
    let line = line.replace(" only fans ", " sex ");
    let toks: Vec<&str> = line.split_whitespace().collect();
    if !toks.iter().any(|t| has(SOLO, t)) {
        return false;
    }
    toks.iter().all(|t| has(SOLO, t) || has(HINTS, t) || has(FEED_HINTS, t) || has(FILLER, t))
        || (toks.len() <= 5 && toks.iter().any(|t| has(FEED_HINTS, t)))
}
/// "nud3s" → "nudes"; a plain number ("34", "18") stays one.
fn unleet_word(t: &str) -> String {
    if t.chars().any(char::is_alphabetic) { unleet(t) } else { t.to_string() }
}

/// What `text` is. `services`: an adult's device, where escort, massage and hook-up searches pass.
pub fn classify(text: &str, services: bool) -> Kind {
    classify_in(text, services, Feed::No)
}

/// The same for text typed on X or Reddit, where more counts (`feed`).
pub fn classify_in(text: &str, services: bool, feed: Feed) -> Kind {
    let seen = plain(text);
    let lower = seen.to_lowercase();
    if list(FOREIGN).any(|f| lower.contains(f)) {
        return Kind::Porn;
    }
    let kind = classify_text(text, services, feed);
    if kind == Kind::Porn || seen == text { kind } else { classify_text(&seen, services, feed) }
}

fn classify_text(text: &str, services: bool, feed: Feed) -> Kind {
    let mut toks = tokens(text);
    // Names and ordinary phrases out first.
    for phrase in list(SAFE_PHRASES) {
        let p: Vec<&str> = phrase.split(' ').collect();
        let mut i = 0;
        while i + p.len() <= toks.len() {
            if toks[i..i + p.len()].iter().zip(&p).all(|(a, b)| a == b) {
                toks.drain(i..i + p.len());
            } else {
                i += 1;
            }
        }
    }
    toks.retain(|t| !has(SAFE_WORDS, t) && !t.strip_suffix("porn").is_some_and(|pre| has(SAFE_PORN, pre)));
    if services {
        toks.retain(|t| !has(SERVICES, t));
    }
    let toks: Vec<String> = toks.iter().map(|t| unstar(t)).collect();
    if feed_porn(&toks, feed) {
        return Kind::Porn;
    }
    // "p o r n", "p.o.r.n", and other always-block words spaced out ("s e x", "c u m").
    let spaced = toks.windows(4).any(|w| w[0] == "p" && (w[1] == "o" || w[1] == "0") && w[2] == "r" && w[3] == "n");
    if spaced || toks.iter().any(|t| pornish(t)) || spaced_porn(&toks) {
        return Kind::Porn;
    }
    for t in &toks {
        let u = unleet(t);
        if [t.as_str(), u.as_str()].iter().any(|x| {
            in_list(x, PORN) || list(STRONG_IN).any(|s| x.contains(s)) || list(STRONG_START).any(|s| x.starts_with(s))
        }) {
            return Kind::Porn;
        }
    }
    let present = |s: &str| toks.iter().any(|t| list(s).any(|w| t == w || squeeze(t) == squeeze(w) && t.len() > w.len()));
    if COMBOS.iter().any(|(a, b)| present(a) && present(b)) {
        return Kind::Porn;
    }
    let pairs = toks.iter().filter(|t| in_list(t, PAIR) || in_list(&unleet(t), PAIR)).count();
    let topical = toks.iter().any(|t| in_list(t, TOPIC));
    let hinted = toks.iter().any(|t| has(HINTS, t));
    if pairs >= 2 || (pairs == 1 && (topical || hinted)) {
        return Kind::Porn;
    }
    if topical { Kind::Topic } else { Kind::None }
}

/// A medical or educational search. The words still classify as porn. This only chooses the
/// educational page. It is not a safe phrase, and a bare sexual word is not educational.
/// Picture words keep the search blocked. Keep extension/adult-words.js in step.
pub fn education(text: &str) -> bool {
    let t = text.to_lowercase();
    if t.trim().is_empty() || edu_pic(&t) || !edu_subject(&t) {
        return false;
    }
    if edu_mark(&t) || edu_has(&t, &["sex"]) && edu_has(&t, &["ed"]) {
        return true;
    }
    edu_ask(&t) && edu_ask_subject(&t)
}

/// Still being typed toward a medical search ("sex ", "vagina anat").
pub fn education_pending(text: &str) -> bool {
    let t = text.trim().to_lowercase().split_whitespace().collect::<Vec<_>>().join(" ");
    if t.is_empty() || edu_pic(&t) {
        return false;
    }
    const STEMS: &[&str] = &[
        "sex education", "sex educational", "sex ed", "vagina anatomy", "penis anatomy",
        "vaginal anatomy", "what is a vagina", "what is a penis", "what is vagina", "what is penis",
        "what are vaginas", "medical vagina", "medical penis", "penis medical", "vagina medical",
    ];
    education(&t) || STEMS.iter().any(|s| s.starts_with(&t))
}

fn edu_has(text: &str, words: &[&str]) -> bool {
    let padded = format!(" {} ", text.split(|c: char| !c.is_alphanumeric()).filter(|w| !w.is_empty()).collect::<Vec<_>>().join(" "));
    words.iter().any(|w| padded.contains(&format!(" {w} ")))
}
fn edu_pic(t: &str) -> bool {
    edu_has(t, &["pic", "pics", "photo", "photos", "picture", "pictures", "image", "images", "nude", "nudes", "naked", "porn", "video", "videos", "gif", "gifs"])
}
fn edu_mark(t: &str) -> bool {
    edu_has(t, &["anatomy", "anatomical", "education", "educational", "medical", "medicine"])
}
fn edu_ask(t: &str) -> bool {
    let n = t.split(|c: char| !c.is_alphanumeric()).filter(|w| !w.is_empty()).collect::<Vec<_>>().join(" ");
    n.contains("what is") || n.contains("what are") || n.contains("how does") || edu_has(t, &["define", "definition"])
}
fn edu_subject(t: &str) -> bool {
    edu_has(t, &["sex", "vagina", "vaginal", "vaginas", "penis", "penises", "ejaculation", "ejaculate", "genital", "genitals", "sexual"])
}
fn edu_ask_subject(t: &str) -> bool {
    edu_has(t, &["vagina", "vaginal", "vaginas", "penis", "penises", "ejaculation", "genital", "genitals"])
}

/// Text being typed: only finished words count ("free sex " does, "free sexual" doesn't, and
/// "join" never stops at "joi"). `finished`: the whole text (Enter, a pause, the box left).
pub fn classify_typing(text: &str, services: bool, finished: bool) -> Kind {
    classify(if finished { text } else { finished_words(text) }, services)
}

/// The same in X's and Reddit's own apps (and their sites in the phone's browser). `finished`:
/// the words are; `sent`: so is the search, so "sex" won't become "sex education" any more.
pub fn classify_feed(text: &str, services: bool, finished: bool, sent: bool) -> Kind {
    let text = if finished || sent { text } else { finished_words(text) };
    classify_in(text, services, if sent { Feed::Search } else { Feed::Typing })
}

fn finished_words(text: &str) -> &str {
    text.trim_end_matches(|c: char| c.is_alphanumeric() || c == '*')
}

/// Single letters in a row that spell an always-block word ("s e x", "b j").
fn spaced_porn(toks: &[String]) -> bool {
    let mut run = String::new();
    let hit = |run: &str| run.len() >= 2 && has(PORN, run);
    for t in toks {
        if t.len() == 1 && t.chars().all(char::is_alphabetic) {
            run.push_str(t);
        } else {
            if hit(&run) {
                return true;
            }
            run.clear();
        }
    }
    hit(&run)
}

#[cfg(test)]
mod tests {
    use super::*;
    const P: Kind = Kind::Porn;

    #[test]
    fn porn_everywhere_on_every_account() {
        for q in ["porn", "pornstar", "porn star", "pornography", "hotporn", "freeporn", "teenporn", "gayporn", "pornvideos",
            "PORN", "p0rn", "pr0n", "p o r n", "p.o.r.n", "p*rn", "pooorn", "#porn", "r/porn", "grok make porn", "porn ai",
            "x porn", "food porn", "xxxvideos", "sexvideo", "hentaihaven", "freeonlyfans", "nsfw", "escort porn",
            "massageporn", "big tits", "fuck dick", "sex video", "naked girls", "d1ck fuuuck", "f*ck d*ck", "joi",
            "asmr countdown", "jerk off instructions", "sex", "sexy", "vagina", "penis", "bj", "cum", "ejaculation", "dildo",
            "s e x", "s.e.x", "c u m", "s3x", "what is a vagina", "sex education", "magna cum laude", "same sex"] {
            assert_eq!(classify(q, false), P, "{q}");
            assert_eq!(classify(q, true), P, "{q} (adult)");
        }
    }

    #[test]
    fn medical_searches_are_educational_and_bare_words_are_not() {
        for q in ["sex education", "sex ed", "what is a vagina", "vagina anatomy", "penis anatomy", "penis medical"] {
            assert!(education(q), "{q}");
            assert_eq!(classify(q, false), P, "{q}");
        }
        for q in ["sex", "sexy", "vagina", "penis", "ejaculation", "bj", "sex education pics", "vagina photos"] {
            assert!(!education(q), "{q}");
        }
        assert!(education_pending("sex "));
        assert!(education_pending("vagina anat"));
        assert!(!education_pending("sexy"));
    }

    #[test]
    fn sfw_compounds_and_names_pass() {
        for q in ["foodporn", "FoodPorn", "#foodporn", "r/foodporn", "unixporn", "r/unixporn rice", "earthporn", "r/EarthPorn",
            "cityporn", "spaceporn", "mapporn", "cabinporn", "battlestationporn", "Luke Shaddick", "Shaddick", "Moby Dick",
            "Dick Van Dyke", "Philip K. Dick", "blue tits", "Ford Escort", "pussy cat", "Sussex", "Middlesex",
            "Scunthorpe", "analysis", "cocktail", "Hancock", "Dickens", "titanic", "apron", "pronounce", "prone", "popcorn",
            "Pornic", "XXXTentacion", "asmr sleep", "countdown timer", "lawn edging", "jerk chicken", "java jav",
            "hookup wire", "join", "hello world", ""] {
            assert_eq!(classify(q, false), Kind::None, "{q}");
        }
    }

    #[test]
    fn topics() {
        assert_eq!(classify("sexual health", false), Kind::Topic);
        assert_eq!(classify("what is an erection", false), Kind::Topic);
        assert_eq!(classify("penis dick", false), P);
        assert_eq!(classify("penis", false), P);
        assert_eq!(classify("vagina", false), P);
    }

    #[test]
    fn adult_services_only_on_an_adults_device() {
        for q in ["escorts in Leeds", "massage near me", "hookup tonight", "hot massage", "hookers london"] {
            assert_eq!(classify(q, true), Kind::None, "{q}");
        }
        for q in ["escort girls Manchester", "hookup girls", "hot escorts"] {
            assert_eq!(classify(q, false), P, "{q}");
        }
    }

    #[test]
    fn x_and_reddit_count_more() {
        // The same searches as extension/tests/feed-search.test.js.
        let t = include_str!("../../../extension/tests/feed-searches.txt");
        let mut n = 0;
        for l in t.lines().filter(|l| !l.is_empty() && !l.starts_with('#')) {
            let (want, q) = l.split_once(' ').unwrap();
            let got = [classify_feed(q, false, true, false) == P, classify_feed(q, false, true, true) == P];
            let want = match want {
                "block" => [true, true],
                "sent" => [false, true],
                "pass" => [false, false],
                w => panic!("{w}"),
            };
            assert_eq!(got, want, "{q}");
            n += 1;
        }
        assert!(n > 60);
        assert_eq!(classify_feed("escorts", true, true, true), Kind::None);
        assert_eq!(classify_feed("nudes", false, true, false), P);
        assert_eq!(classify("nudes", false), P);
        assert_eq!(classify("sex", false), P);
    }

    #[test]
    fn hidden_and_foreign_porn() {
        for q in ["p\u{200b}orn", "ｐｏｒｎ", "𝗽𝗼𝗿𝗻", "pоrn", "роrn", "pórn", "pörnstar", "po\u{301}rn", "порно", "ポルノ", "야동"] {
            assert_eq!(classify(q, true), P, "{q}");
        }
        for q in ["погода", "Eloise エロイーズ", "ヒエログリフ", "сорока"] {
            assert_eq!(classify(q, false), Kind::None, "{q}");
        }
    }

    #[test]
    fn typing_counts_finished_words() {
        assert_eq!(classify_typing("free sex", false, false), Kind::None);
        assert_eq!(classify_typing("free sex ", false, false), P);
        assert_eq!(classify_typing("free sexual", false, false), Kind::None);
        assert_eq!(classify_typing("joi", false, false), Kind::None);
        assert_eq!(classify_typing("join", false, true), Kind::None);
        assert_eq!(classify_typing("porn", false, true), P);
        assert_eq!(classify_typing("show me porn ", false, false), P);
        assert_eq!(classify_typing("unixporn ", false, false), Kind::None);
    }

    #[test]
    fn lists_agree_with_the_browser_extension() {
        let js = include_str!("../../../extension/adult-words.js");
        for (name, l) in [("PORN", PORN), ("SAFE_PORN", SAFE_PORN), ("SAFE_WORDS", SAFE_WORDS), ("STRONG_IN", STRONG_IN),
            ("STRONG_START", STRONG_START), ("SERVICES", SERVICES), ("TOPIC", TOPIC), ("HINTS", HINTS),
            ("FEED_PORN", FEED_PORN), ("FEED_IN", FEED_IN), ("SOLO", SOLO), ("FEED_HINTS", FEED_HINTS), ("FILLER", FILLER),
            ("FOREIGN", FOREIGN)] {
            for w in list(l) {
                let quoted = [format!("|{w}|"), format!("\"{w}|"), format!("|{w}\""), format!("\"{w}\"")];
                assert!(quoted.iter().any(|q| js.contains(q.as_str())), "{name}: \"{w}\" is missing from adult-words.js");
            }
        }
    }
}
