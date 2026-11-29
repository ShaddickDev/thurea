// Adult search words, shared by the porn blocker (pornblock-bg.js), the search check page
// (search-check.js) and the image blur (blur.js, through the background). Needs
// lib/obscenity.min.js loaded first: obscenity's English list also finds disguised spellings
// ("d1ck", "fuuuck", "p0rn"); Thurea's lists below add porn sites and words it doesn't have.
//
// Words count only as whole words: "shaddick", "analysis" or "sussex" never match "dick",
// "anal" or "sex". Some words are also names or ordinary words (Dick Van Dyke, Moby Dick,
// cum laude, blue tits, pussy cat, Ford Escort, the naked eye...), so they count only in
// context: next to another adult word or a hint word anywhere in the same search
// ("fuck dick", "big tits", "sex video"). Alone they search normally, with SafeSearch on.
globalThis.thureaAdult ||= (() => {
  const list = s => s.split("|");
  // Only ever mean porn: one is enough.
  const porn = list("porn|porno|porns|pornhub|xvideos|xnxx|xhamster|redtube|youporn|spankbang|xxx|onlyfans|fansly|" +
    "milf|nsfw|hentai|rule34|boobs|titties|blowjob|handjob|cumshot|creampie|camgirl|camgirls|" +
    "bdsm|femdom|fetish|stripchat|chaturbate|bukkake|gangbang|threesome|deepthroat|" +
    "erotic|erotica|upskirt|downblouse|sexting|camsex|webcamsex|playboy|brazzers|bangbros");
  // Porn only in context (see above).
  const pair = list("sex|sexy|nude|nudes|naked|tits|pussy|fuck|fucking|fucked|cock|cocks|dick|dicks|anal|cum|" +
    "escort|escorts|squirt|squirting|jav|joi|cei|nipples|topless|lingerie|thong|hookup");
  // Words that make a context word count ("big dick", "nude pics"). Never adult on their own.
  const hints = list("big|huge|massive|thick|hard|small|tiny|hairy|shaved|wet|hot|horny|suck|sucks|sucking|" +
    "lick|licking|riding|pic|pics|photo|photos|video|videos|vid|vids|gif|gifs|clip|clips|live|cam|cams|" +
    "girl|girls|gay|lesbian|teen|teens|amateur|homemade|free");
  // Broader adult topics (not porn as such): on search engines these go to the AI answer.
  const topic = list("sexual|sexuality|sexually|intercourse|orgasm|orgasms|masturbate|masturbates|masturbation|" +
    "masturbating|erection|erections|genital|genitals|vagina|vaginal|penis|clitoris|kink|kinky|horny|stripper|" +
    "strippers|striptease|swingers|nudist|nudity|sexdoll|sexdolls|seduce|seductive|seduction|aroused|arousal|" +
    "foreplay|condom|condoms");
  const PORN = new Set(porn), PAIR = new Set(pair), HINT = new Set(hints), TOPIC = new Set(topic);
  const words = text => String(text || "").toLowerCase().split(/[^\p{L}\p{N}]+/u).filter(Boolean);

  // Names and ordinary phrases that contain a context word: taken out of the search before it is
  // read, so "Moby Dick video" stays a book search.
  const SAFE_PHRASES = list("moby dick|dick van dyke|philip k dick|philip k. dick|dick tracy|dick whittington|dick turpin|" +
    "dick cheney|dick smith|dick francis|spotted dick|cum laude|summa cum|magna cum|blue tit|blue tits|great tit|great tits|" +
    "coal tit|coal tits|long-tailed tit|tit for tat|pussy willow|pussy cat|pussycat dolls|puss in boots|sex education|" +
    "sex ed|sex of|same sex|same-sex|opposite sex|sex discrimination|sex offender|cock-a-doodle-doo|cocker spaniel|" +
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

  // "porn", "topic" or "" for a search.
  const classify = raw => {
    const text = String(raw || "").toLowerCase().replace(safeRe, "$1 ");
    const w = words(text);
    const found = obscene(text);
    if (w.some(t => PORN.has(t)) || found.some(f => OB_PORN.has(f.word))) return "porn";
    // Words in context: Thurea's own, plus obscenity's (one per place in the search).
    const places = new Set();
    for (const m of text.matchAll(/[\p{L}\p{N}]+/gu)) { if (PAIR.has(m[0])) places.add(m.index); }
    for (const f of found) if (OB_PAIR.has(f.word)) places.add(f.at);
    const topical = w.some(t => TOPIC.has(t)) || found.some(f => OB_TOPIC.has(f.word));
    if (places.size >= 2 || (places.size === 1 && (topical || w.some(t => HINT.has(t))))) return "porn";
    return topical ? "topic" : "";
  };
  return { porn, pair, hints, topic, words, classify };
})();

// The same address with the last letter of every context word in its search parameters
// percent-encoded ("moby+dick" → "moby+dic%6B", also inside other words): the site reads the
// same search, and the word rules (which look for plain letters) can't match it again.
// Used by search-check.js.
globalThis.thureaAdultPass ||= address => {
  const words = new RegExp(thureaAdult.pair.join("|"), "gi");
  const hide = w => w.slice(0, -1) + "%" + w.charCodeAt(w.length - 1).toString(16).toUpperCase();
  return address.replace(/([?&](?:q|p|query|text|search_query)=)([^&#]*)/gi, (_, key, value) => key + value.replace(words, hide));
};
