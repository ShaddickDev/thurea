// Adult search words, shared by the porn blocker (pornblock-bg.js), the search check page
// (search-check.js) and the image blur (blur.js, through the background). Needs
// lib/obscenity.min.js loaded first: obscenity's English list also finds disguised spellings
// ("d1ck", "fuuuck", "p0rn"); Thurea's lists below add porn sites and words it doesn't have.
//
// Words count only as whole words: "shaddick", "analysis" or "sussex" never match "dick",
// "anal" or "sex". Sexual search words (sex, sexy, vagina, penis, bj, joi, cei, cum,
// ejaculation, dildo, and the rest of the always-block list) count on their own, also
// spaced out ("s e x") or disguised ("s3x"). "sex" and "cum" as their own words always
// block, including in phrases that used to be taken out (sex education, cum laude).
// Names that contain other words (Moby Dick, naked eye) are still taken out first.
// Sexual words that used to need context (dick, tits, naked, fuck) now count on their own.
// Names that contain them (Moby Dick, blue tits, naked eye) are taken out first and still pass.
globalThis.thureaAdult ||= (() => {
  const list = s => s.split("|");
  // Only ever mean porn: one is enough.
  const porn = list("porn|porno|porns|pornhub|xvideos|xnxx|xhamster|redtube|youporn|spankbang|xxx|onlyfans|fansly|" +
    "milf|nsfw|hentai|rule34|boobs|titties|blowjob|handjob|cumshot|creampie|camgirl|camgirls|" +
    "bdsm|femdom|fetish|stripchat|chaturbate|bukkake|gangbang|threesome|deepthroat|" +
    "erotic|erotica|upskirt|downblouse|sexting|camsex|webcamsex|playboy|brazzers|bangbros|" +
    "joi|jois|cei|gooning|gooner|gooners|" +
    // Sexual searches: one is enough, on every site and in every app's search.
    "sex|sexy|sexo|sexe|vagina|vaginal|vaginas|penis|penises|bj|bjs|cum|cums|ejaculation|ejaculations|ejaculate|ejaculates|" +
    "dildo|dildos|nude|nudes|naked|tits|pussy|fuck|fucking|cock|cocks|dick|dicks|anal|orgasm|masturbation|masturbate|horny");
  // Porn only in context (see above).
  const pair = list("sex|sexy|nude|nudes|naked|tits|pussy|fuck|fucking|fucked|cock|cocks|dick|dicks|anal|cum|" +
    "escort|escorts|squirt|squirting|jav|nipples|topless|lingerie|thong|hookup|" +
    // Only in the combinations below (COMBOS), never with a hint word: "asmr video" is fine.
    "asmr|countdown|countdowns|edging|jerk");
  // Words that make a context word count ("big dick", "nude pics"). Never adult on their own.
  const hints = list("big|huge|massive|thick|hard|small|tiny|hairy|shaved|wet|hot|horny|suck|sucks|sucking|" +
    "lick|licking|riding|pic|pics|photo|photos|video|videos|vid|vids|gif|gifs|clip|clips|live|cam|cams|" +
    "girl|girls|gay|lesbian|teen|teens|amateur|homemade|free");
  // Broader adult topics (not porn as such): on search engines these go to the AI answer.
  const topic = list("sexual|sexuality|sexually|intercourse|orgasm|orgasms|masturbate|masturbates|masturbation|" +
    "masturbating|erection|erections|genital|genitals|vagina|vaginal|penis|clitoris|kink|kinky|horny|stripper|" +
    "strippers|striptease|swingers|nudist|nudity|sexdoll|sexdolls|seduce|seductive|seduction|aroused|arousal|" +
    "foreplay|condom|condoms");
  // Looking for an escort, a massage or a paid hook-up: on an adult's account these words don't
  // count (classify(text, { services: true })), so "escorts in Leeds" searches normally while
  // "escort porn" is still porn. On a child's account they count as above.
  const services = list("escort|escorts|escorting|hookup|hookups|hooker|hookers|massage|massages|masseuse|masseuses|" +
    "vivastreet");
  const servicesRe = new RegExp(`(^|[^\\p{L}])(?:${services.join("|")})(?=[^\\p{L}]|$)`, "giu");
  // Countdown-style instruction videos (JOI/CEI): "asmr countdown", "cum countdown", "asmr edging".
  const COMBO_ONLY = new Set(list("asmr|countdown|countdowns|edging|jerk"));
  const COMBOS = [
    [list("asmr"), list("countdown|countdowns|edging|edge|stroke|stroking|jerk|instruction|instructions|cum|goon")],
    [list("countdown|countdowns"), list("cum|edging|edge|stroke|stroking|jerk|wank|wanking|goon|fap|fapping|instruction|instructions")],
    [list("edging"), list("cum|stroke|stroking|jerk|instruction|instructions|challenge|game")],
    [list("jerk"), list("off|instruction|instructions")],
  ];
  // Porn sites and words that are porn wherever they are inside a word ("xvideosfree",
  // "hentaihaven", "freeonlyfans"), and words that start one ("xxxvideos", "sexvideo").
  const STRONG_IN = list("pornhub|xvideo|xnxx|xhamster|redtube|youporn|spankbang|onlyfans|fansly|hentai|chaturbate|" +
    "stripchat|brazzers|bangbros|rule34|camgirl|camsex|blowjob|handjob|cumshot|creampie|bukkake|gangbang|deepthroat|" +
    "vagina|penis|dildo|ejaculat");
  const STRONG_START = list("xxx|sexvid|sexcam|sextape|sexchat|freesex|livesex|nudepic|nudevid|nsfw");
  const PORN = new Set(porn), PAIR = new Set(pair.filter(w => !COMBO_ONLY.has(w))), HINT = new Set(hints), TOPIC = new Set(topic);
  const words = text => String(text || "").toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean);

  // "porn" inside another word ("pornstar", "hotporn", "pornography", "pr0nvids") is porn too,
  // except these SFW communities and hashtags, where "porn" only means "beautiful pictures of"
  // (Reddit's SFW Porn Network, r/unixporn, #foodporn). Only as one word: "food porn" with a
  // space is still porn. Keep crates/thurea-core/src/words.rs in step (a test checks).
  const SAFE_PORN = list("food|earth|unix|city|sky|space|water|fire|village|winter|autumn|weather|botanical|lake|" +
    "mushroom|abandoned|architecture|infrastructure|machine|military|rural|road|house|room|design|exposure|" +
    "cabin|car|book|map|history|macro|tech|desk|ruin|sea|geology|destruction|aerial|bridge|castle|" +
    "desert|forest|garden|glacier|mountain|volcano|storm|cloud|sunset|astro|plant|tree|flower|bird|" +
    "interior|furniture|tool|cable|wiring|data|label|typography|album|poster|" +
    "retro|rail|train|transit|ship|boat|plane|aviation|bike|knife|pen|keyboard|terminal|code|linux|server|" +
    "homelab|network|battlestation|lego|craft|wood|metal|stone|paper|neon|urban|skyline|powerwashing|cleaning|" +
    "organizing|quotes|science|coffee|tea|wine|beer|cocktail|bread|cake|pizza|burger|sushi|steak|bbq|cheese|" +
    "dessert|breakfast|travel|aurora|galaxy|nebula|planet|rocket|fossil|spreadsheet|music|guitar|" +
    "synth|vinyl|productivity");
  // Real words and names that only look like the above: Pornic and Pornichet (towns in France),
  // XXXTentacion (a rapper).
  const SAFE_WORDS = list("pornic|pornichet|xxxtentacion");
  const safeWordRe = new RegExp(`(^|[^\\p{L}])(?:${SAFE_WORDS.join("|")})(?=[^\\p{L}]|$)`, "giu");
  const safePornRe = new RegExp(`(^|[^\\p{L}])(?:${SAFE_PORN.join("|")})porn(?=[^\\p{L}]|$)`, "giu");
  // Leetspeak inside a word: "p0rn", "pr0n", "p()rn", "porn" with dots or stars between the letters.
  const pornish = tok => /p+[o0]+r+n+|p+r+0+n+/.test(tok);

  // "porn" in other alphabets, anywhere in a search.
  const FOREIGN = list("порно|порнуха|ポルノ|エロ動画|エロ画像|エロい|無修正|色情|포르노|야동|سكس|إباحي|πορνο|πορνό|पोर्न");
  // Characters that can't be seen, put inside a word to hide it ("p\u200Born").
  const INVISIBLE = /[\u00AD\u200B-\u200F\u2060-\u2064\uFEFF]/g;

  // ── X and Reddit ── (opts.feed). They have no SafeSearch: one word that is harmless on Google
  // ("nudes", "tits", "sex") fills the page with porn there, so more counts on those two:
  //  - FEED_PORN words and phrases, and FEED_IN inside any word ("asiansgonewild");
  //  - a whole search that is only SOLO words, with or without hint words ("sex", "big ass");
  //  - a short search with a SOLO word next to a FEED_HINTS word ("naked women").
  // "sex education", "Moby Dick" and other longer searches are read as everywhere else.
  // opts.feed is "typing" while a search isn't finished ("sex" on the way to "sex education"):
  // then only the first kind counts. Keep words.rs in step (a test checks).
  const FEED_PORN = list("nudes|milfs|ecchi|pawg|rule 34|blow job|blow jobs|hand job|hand jobs|cum shot|cum shots|cam girl|cam girls|sex tape|sex tapes|strip tease");
  const FEED_IN = list("gonewild|realgirls|nsfw");
  const SOLO = list("sex|sexy|sexo|sexe|nude|naked|tit|tits|titty|pussy|pussies|cock|cocks|dick|dicks|anal|cum|ass|asses|busty|bbw|squirt|squirting|jav|nipple|nipples|topless|lingerie|thong|thongs|escort|escorts|hookup|hookups|slut|sluts|whore|whores|horny|kink|kinky|nudity|nudist|nudists|stripper|strippers|striptease|swingers|masturbating|masturbation|penis|vagina|orgasm|orgasms|only fans");
  const FEED_HINTS = list("women|woman|leak|leaks|leaked|celeb|celebs|celebrity|celebrities|asian|ebony|latina|18");
  const FILLER = list("r|u|the|a|best|new|top|hd");
  const LEET = { 0: "o", 1: "i", 3: "e", 4: "a", 5: "s", 7: "t" };
  const spacedPorn = toks => {
    let run = "";
    const hit = () => run.length >= 2 && PORN.has(run);
    for (const t of toks) {
      if (t.length === 1 && /\p{L}/u.test(t)) run += t;
      else { if (hit()) return true; run = ""; }
    }
    return hit();
  };
  const feedPorn = (text, typing) => {
    // "nud3s" → "nudes", "nùdes" → "nudes"; a plain number ("34", "18") stays one.
    const plain = t => /\p{L}/u.test(t) ? t.replace(/[013457]/g, d => LEET[d]) : t;
    const w = words(text.normalize("NFKD").replace(/\p{Mn}/gu, "")).map(plain), line = ` ${w.join(" ")} `;
    if (w.some(t => FEED_IN.some(s => t.includes(s))) || FEED_PORN.some(p => line.includes(` ${p} `))) return true;
    if (typing) return false;
    const solo = new Set(SOLO), hint = new Set(FEED_HINTS);
    const toks = line.replace(/ only fans /g, " onlyfans ").trim().split(" ").map(t => t === "onlyfans" ? "sex" : t);
    if (!toks.some(t => solo.has(t))) return false;
    return toks.every(t => solo.has(t) || HINT.has(t) || hint.has(t) || FILLER.includes(t)) ||
      (toks.length <= 5 && toks.some(t => hint.has(t)));
  };
  const isFeed = host => /(^|\.)(x|twitter|reddit)\.com$/i.test(String(host || ""));
  // What an address on X or Reddit searches for without a query: /hashtag/<tag> on X, and the
  // community's name (/r/<name>) or topic (/t/<topic>) on Reddit.
  const feedPath = url => {
    try {
      const u = new URL(url);
      if (!isFeed(u.hostname)) return null;
      const m = /^\/(hashtag|r|t)\/([^/]+)/i.exec(u.pathname);
      if (!m || (/reddit\.com$/i.test(u.hostname) ? /^hashtag$/i : /^[rt]$/i).test(m[1])) return null;
      // A community's name alone is no search: r/sex is left to social.js, r/gonewild isn't.
      return { text: decodeURIComponent(m[2]), feed: m[1].toLowerCase() === "r" ? "typing" : true };
    } catch { return null; }
  };

  // Names and ordinary phrases that contain a context word: taken out of the search before it is
  // read, so "Moby Dick video" stays a book search.
  const SAFE_PHRASES = list("moby dick|dick van dyke|philip k dick|philip k. dick|dick tracy|dick whittington|dick turpin|" +
    "dick cheney|dick smith|dick francis|spotted dick|blue tit|blue tits|great tit|great tits|" +
    "coal tit|coal tits|long-tailed tit|tit for tat|pussy willow|pussy cat|pussycat dolls|puss in boots|" +
    "cock-a-doodle-doo|cocker spaniel|" +
    "weather cock|ford escort|escort mission|naked eye|naked juice|the naked chef|anal gland|anal glands");
  const safeRe = new RegExp(`(^|[^\\p{L}])(?:${SAFE_PHRASES.map(p => p.replace(/[.*+?^${}()|[\]\\]/g, "\\$&").replace(/[\s-]+/g, "[\\s+-]+")).join("|")})(?=[^\\p{L}]|$)`, "giu");

  // obscenity's words, split by what they mean for the porn blocker. Swear words and slurs that
  // aren't sexual (shit, bitch, ...) aren't porn searches and are ignored here.
  const OB_PORN = new Set(list("blowjob|buttplug|deepthroat|dildo|doggystyle|double penetration|fellatio|finger bang|fisting|" +
    "gangbang|handjob|hentai|jerk off|jizz|lubejob|porn|felch|bestiality|incest|orgy|boob"));
  const OB_PAIR = new Set(list("anal|anus|cock|cum|dick|fuck|pussy|sex|tit|hooker|slut|whore|wank|prick|twat|cunt|semen|ejaculate"));
  const OB_TOPIC = new Set(list("masturbate|orgasm|penis|vagina"));
  // A match only counts as a whole word, with an ordinary ending at most ("dicks", "fucking"):
  // "shaddick", "hancock" and "titanic" don't count.
  const ENDING = /^(?:s|es|ed|er|ers|ing|ings|in|y|ie|ies|o|os|z)?(?![\p{L}])/u;
  let matcher = null, dataset = null;
  const obscene = text => {
    if (!globalThis.obscenity) return [];
    if (!matcher) {
      const { RegExpMatcher, englishDataset, englishRecommendedTransformers } = globalThis.obscenity;
      dataset = englishDataset;
      matcher = new RegExpMatcher({ ...englishDataset.build(), ...englishRecommendedTransformers });
    }
    const out = [];
    for (const m of matcher.getAllMatches(text)) {
      if (m.startIndex > 0 && /\p{L}/u.test(text[m.startIndex - 1])) continue;
      if (!ENDING.test(text.slice(m.endIndex + 1))) continue;
      const word = dataset.getPayloadWithPhraseMetadata(m).phraseMetadata?.originalWord;
      if (word) out.push({ word, at: m.startIndex });
    }
    return out;
  };

  // "f*ck", "d**k": a word with * for letters becomes the listed word it can only be.
  const KNOWN = [...porn, ...pair, ...topic, ...list("fuck|dick|cock|cunt|pussy|slut|whore|porn|tits")];
  const unstar = text => text.replace(/[\p{L}*]*\*[\p{L}*]*/gu, tok => {
    if (!/\p{L}/u.test(tok)) return tok;
    const re = new RegExp(`^${tok.replace(/\*/g, "\\p{L}")}$`, "u");
    return KNOWN.find(w => re.test(w)) || tok;
  });

  // "porn", "topic" or "" for a search. opts.services: an adult's account (see `services`).
  // opts.feed: a search on X or Reddit (true, or "typing"; see FEED_PORN).
  const classify = (raw, opts) => {
    const all = String(raw || ""), seen = all.replace(INVISIBLE, "");
    if (FOREIGN.some(f => seen.toLowerCase().includes(f))) return "porn";
    const kind = classifyText(all, opts);
    return kind === "porn" || seen === all ? kind : classifyText(seen, opts);
  };
  const classifyText = (raw, opts) => {
    let text = unstar(String(raw || "").toLowerCase().replace(safeRe, "$1 ").replace(safePornRe, "$1 ").replace(safeWordRe, "$1 "));
    if (opts && opts.services) text = text.replace(servicesRe, "$1 ");
    if (opts && opts.feed && feedPorn(text, opts.feed === "typing")) return "porn";
    // "porn" anywhere in a word, and spaced or dotted out ("p o r n", "p.o.r.n").
    if (words(text).some(pornish) || /(^|[^\p{L}])p[\s._*-]+[o0][\s._*-]+r[\s._*-]+n(?=[^\p{L}]|$)/u.test(text)) return "porn";
    if (words(text).some(t => STRONG_IN.some(s => t.includes(s)) || STRONG_START.some(s => t.startsWith(s)))) return "porn";
    const w = words(text.replace(/\bcount[\s+-]+down(s?)\b/g, "countdown$1"));
    const found = obscene(text);
    const plainTok = t => PORN.has(t) || PORN.has(t.replace(/[013457]/g, d => LEET[d]));
    if (w.some(plainTok) || found.some(f => OB_PORN.has(f.word) || PORN.has(f.word))) return "porn";
    // Spaced or dotted out: "s e x", "c.u.m", "b j".
    if (spacedPorn(w)) return "porn";
    if (COMBOS.some(([a, b]) => w.some(t => a.includes(t)) && w.some(t => b.includes(t)))) return "porn";
    // Words in context: Thurea's own, plus obscenity's (one per place in the search).
    const places = new Set();
    for (const m of text.matchAll(/[\p{L}\p{N}]+/gu)) { if (PAIR.has(m[0])) places.add(m.index); }
    for (const f of found) if (OB_PAIR.has(f.word)) places.add(f.at);
    const topical = w.some(t => TOPIC.has(t)) || found.some(f => OB_TOPIC.has(f.word));
    if (places.size >= 2 || (places.size === 1 && (topical || w.some(t => HINT.has(t))))) return "porn";
    return topical ? "topic" : "";
  };
  // A word with numbers or * among its letters, as a regex for the search rules ("d1ck", "p0rn",
  // "f*ck"; also innocent ones like "w3schools", which search-check.html lets through).
  const disguised = "[a-z0-9*]*[a-z][0-9*]+[a-z][a-z0-9*]*";
  // Image-result pages. An adult or anatomy image search is blocked; it is not an ordinary search.
  const imageSearch = url => {
    try {
      const u = new URL(url), p = u.searchParams, path = u.pathname;
      return p.get("tbm") === "isch" || p.get("udm") === "2" || p.get("ia") === "images" || p.get("iax") === "images"
        || /\/images(?:\/|$)/i.test(path);
    } catch { return false; }
  };
  // Anatomy searches are not an allowance: the words stay classified as they are. Images on
  // those result pages are covered, and the image tab is blocked.
  const anatomy = text => /\b(?:anatomy|anatomical|reproductive|genitalia)\b/i.test(String(text || ""));
  const cover = (text, opts) => !!classify(text, opts) || anatomy(text);
  // A medical or educational search. The words still classify as porn. This only chooses the
  // educational page: AI Mode, SafeSearch, images covered. It is not a safe phrase, and a bare
  // sexual word is not educational. Picture words keep the search blocked.
  const EDU_PIC = /\b(?:pic|pics|photo|photos|picture|pictures|image|images|nude|nudes|naked|porn|video|videos|gif|gifs)\b/i;
  const EDU_MARK = /\b(?:anatomy|anatomical|education|educational|medical|medicine)\b/i;
  const EDU_SEX_ED = /\bsex\s+ed\b/i;
  const EDU_ASK = /\b(?:what is|what are|how does|define|definition)\b/i;
  const EDU_SUBJECT = /\b(?:sex|vagina|vaginal|vaginas|penis|penises|ejaculation|ejaculate|genital|genitals|sexual)\b/i;
  const EDU_ASK_SUBJECT = /\b(?:vagina|vaginal|vaginas|penis|penises|ejaculation|genital|genitals)\b/i;
  const education = text => {
    const t = String(text || "");
    if (!t.trim() || EDU_PIC.test(t) || !EDU_SUBJECT.test(t)) return false;
    if (EDU_MARK.test(t) || EDU_SEX_ED.test(t)) return true;
    return EDU_ASK.test(t) && EDU_ASK_SUBJECT.test(t);
  };
  // Still being typed toward one of those searches ("sex ", "vagina anat"). A bare word sent
  // as the whole search is not educational.
  const EDU_STEMS = ["sex education", "sex educational", "sex ed", "vagina anatomy", "penis anatomy",
    "vaginal anatomy", "what is a vagina", "what is a penis", "what is vagina", "what is penis",
    "what are vaginas", "medical vagina", "medical penis", "penis medical", "vagina medical"];
  const educationPending = text => {
    const t = String(text || "").trim().toLowerCase().replace(/\s+/g, " ");
    if (!t || EDU_PIC.test(t)) return false;
    return education(t) || EDU_STEMS.some(s => s.startsWith(t));
  };
  return { porn, pair, hints, topic, services, safePorn: SAFE_PORN, safeWords: SAFE_WORDS, strongIn: STRONG_IN, strongStart: STRONG_START,
    compound: ["porn", ...STRONG_IN, ...STRONG_START],
    feedLists: { FEED_PORN, FEED_IN, SOLO, FEED_HINTS, FILLER, FOREIGN },
    words, classify, isFeed, feedPath, disguised, imageSearch, anatomy, cover, education, educationPending };
})();

// The same address with its search parameters made invisible to the search rules, which look
// for plain characters: the last letter of every context word (also stretched, "fuuuck", or
// inside other words) and every number or * between letters are percent-encoded
// ("moby+dick" → "moby+dic%6B", "w3schools" → "w%33schools"). The site reads the same search.
// Used by search-check.js.
globalThis.thureaAdultPass ||= address => {
  // Context words, and "porn" inside the SFW compounds ("unixporn") the compound rule would catch.
  const words = new RegExp([...thureaAdult.pair, ...thureaAdult.compound].map(w => w.replace(/[a-z]/g, "$&+")).join("|"), "gi");
  const hex = c => "%" + c.charCodeAt(0).toString(16).toUpperCase().padStart(2, "0");
  const hide = w => w.slice(0, -1) + hex(w.slice(-1));
  return address.replace(/([?&](?:q|p|query|text|search_query)=)([^&#]*)/gi, (_, key, value) => key + value
    .replace(/([a-z])([0-9*]+)(?=[a-z])/gi, (_, a, d) => a + [...d].map(hex).join(""))
    .replace(words, hide));
};
