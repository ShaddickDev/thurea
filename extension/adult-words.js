// Adult search words, shared by the porn blocker (pornblock-bg.js), the search check page
// (search-check.js) and the image blur (blur.js).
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
  // "porn", "topic" or "" for a search.
  const classify = text => {
    const w = words(text);
    if (w.some(t => PORN.has(t))) return "porn";
    const paired = w.filter(t => PAIR.has(t)).length;
    if (paired >= 2 || (paired === 1 && w.some(t => HINT.has(t) || TOPIC.has(t)))) return "porn";
    return w.some(t => TOPIC.has(t)) ? "topic" : "";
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
