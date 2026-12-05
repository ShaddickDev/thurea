//! Is this text a porn search? The same answer as the browser extension's word list
//! (extension/adult-words.js), for text typed into apps where there's no browser in between: X,
//! Grok, Reddit, TikTok and any other app's search or chat box on the phone.
//!
//! * Porn words count on their own ("porn", "pornhub", "nsfw"), also inside a longer word
//!   ("pornstar", "hotporn", "hentaihaven"), spaced out ("p o r n") or disguised ("p0rn", "pr0n").
//! * SFW compounds pass: Reddit's SFW Porn Network and hashtags (foodporn, unixporn, earthporn).
//! * Words that are also names or ordinary words ("dick", "cum", "tits", "escort") count only in
//!   context: next to another such word or a hint word ("big tits", "sex video"). Names and
//!   phrases (Moby Dick, cum laude, Ford Escort, Shaddick) never count.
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
    "joi|jois|cei|gooning|gooner|gooners");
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
const SERVICES: &str = "escort|escorts|escorting|hookup|hookups|hooker|hookers|massage|massages|masseuse|masseuses|vivastreet|adultwork";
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
    "stripchat|brazzers|bangbros|rule34|camgirl|camsex|blowjob|handjob|cumshot|creampie|bukkake|gangbang|deepthroat");
const STRONG_START: &str = "xxx|sexvid|sexcam|sextape|sexchat|freesex|livesex|nudepic|nudevid|nsfw";
// Names and ordinary phrases that contain a context word.
const SAFE_PHRASES: &str = concat!("moby dick|dick van dyke|philip k dick|dick tracy|dick whittington|dick turpin|",
    "dick cheney|dick smith|dick francis|spotted dick|cum laude|summa cum|magna cum|blue tit|blue tits|great tit|great tits|",
    "coal tit|coal tits|long tailed tit|tit for tat|pussy willow|pussy cat|pussycat dolls|puss in boots|sex education|",
    "sex ed|sex of|same sex|opposite sex|sex discrimination|sex offender|cock a doodle doo|cocker spaniel|",
    "weather cock|ford escort|escort mission|naked eye|naked juice|the naked chef|anal gland|anal glands");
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

/// What `text` is. `services`: an adult's device, where escort, massage and hook-up searches pass.
pub fn classify(text: &str, services: bool) -> Kind {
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
    // "p o r n", "p.o.r.n"
    let spaced = toks.windows(4).any(|w| w[0] == "p" && (w[1] == "o" || w[1] == "0") && w[2] == "r" && w[3] == "n");
    if spaced || toks.iter().any(|t| pornish(t)) {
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

/// Text being typed: only finished words count ("free sex " does, "free sexual" doesn't, and
/// "join" never stops at "joi"). `finished`: the whole text (Enter, a pause, the box left).
pub fn classify_typing(text: &str, services: bool, finished: bool) -> Kind {
    if finished {
        return classify(text, services);
    }
    let done = text.trim_end_matches(|c: char| c.is_alphanumeric() || c == '*');
    classify(done, services)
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
            "asmr countdown", "jerk off instructions"] {
            assert_eq!(classify(q, false), P, "{q}");
            assert_eq!(classify(q, true), P, "{q} (adult)");
        }
    }

    #[test]
    fn sfw_compounds_and_names_pass() {
        for q in ["foodporn", "FoodPorn", "#foodporn", "r/foodporn", "unixporn", "r/unixporn rice", "earthporn", "r/EarthPorn",
            "cityporn", "spaceporn", "mapporn", "cabinporn", "battlestationporn", "Luke Shaddick", "Shaddick", "Moby Dick",
            "Dick Van Dyke", "Philip K. Dick", "magna cum laude", "blue tits", "Ford Escort", "pussy cat", "Sussex", "Middlesex",
            "Scunthorpe", "analysis", "cocktail", "Hancock", "Dickens", "titanic", "apron", "pronounce", "prone", "popcorn",
            "Pornic", "XXXTentacion", "asmr sleep", "countdown timer", "lawn edging", "jerk chicken", "dicks", "java jav",
            "hookup wire", "sex of my baby", "join", "hello world", ""] {
            assert_eq!(classify(q, false), Kind::None, "{q}");
        }
    }

    #[test]
    fn topics() {
        assert_eq!(classify("sexual health", false), Kind::Topic);
        assert_eq!(classify("what is an erection", false), Kind::Topic);
        assert_eq!(classify("penis dick", false), P);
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
            ("STRONG_START", STRONG_START), ("SERVICES", SERVICES), ("TOPIC", TOPIC), ("HINTS", HINTS)] {
            for w in list(l) {
                let quoted = [format!("|{w}|"), format!("\"{w}|"), format!("|{w}\""), format!("\"{w}\"")];
                assert!(quoted.iter().any(|q| js.contains(q.as_str())), "{name}: \"{w}\" is missing from adult-words.js");
            }
        }
    }
}
