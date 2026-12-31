// node --test extension/tests/*.test.js
// The porn blocker's search words (adult-words.js): whole words only. Sexual search words
// count on their own; other words that are also names still count only in context.
const test = require("node:test");
const assert = require("node:assert");
require("../lib/obscenity.min.js");
require("../adult-words.js");
const { classify } = globalThis.thureaAdult, pass = globalThis.thureaAdultPass;

test("names and ordinary words are not adult", () => {
  for (const q of ["Luke Shaddick", "shaddick", "ShaddickDev github", "Moby Dick", "Dick Van Dyke", "Philip K. Dick",
    "blue tits", "pussy cat", "Ford Escort", "naked eye", "analysis", "anal gland",
    "Sussex", "Scunthorpe", "cocktail", "cock-a-doodle-doo", "hookup wire", "java jav", "Hancock", "Dickens",
    "Moby Dick video", "Moby Dick audiobook free", "titanic", "shit"])
    assert.strictEqual(classify(q), "", q);
});

test("porn in context is adult", () => {
  for (const q of ["fuck dick", "dick fuck", "big dick", "dick pics", "big tits", "sex video", "naked girls",
    "free sex", "wet pussy", "cum on tits", "my big hard cock", "FUCK-DICK", "fuck  dick",
    "d1ck fuuuck", "big d1ck", "p0rn", "f*ck d*ck", "s*x video"])
    assert.strictEqual(classify(q), "porn", q);
});

test("porn words count on their own", () => {
  for (const q of ["porn", "pornhub", "luke porn", "Hentai", "onlyfans leaks", "rule34"])
    assert.strictEqual(classify(q), "porn", q);
});

test("sexual search words count on their own, spaced out and disguised", () => {
  for (const q of ["sex", "sexy", "Sexy", "vagina", "penis", "bj", "joi", "cei", "cum", "ejaculation", "dildo",
    "s e x", "s.e.x", "c u m", "b j", "s3x", "s*x", "d1ldo", "what is a vagina", "penis size"])
    assert.strictEqual(classify(q), "porn", q);
  for (const q of ["sex education", "sex of my baby", "same sex", "magna cum laude", "cum laude", "fuck you song", "dicks"])
    assert.strictEqual(classify(q), "porn", q);
  for (const q of ["Sussex", "analysis", "join"])
    assert.strictEqual(classify(q), "", q);
});

test("adult topics", () => {
  for (const q of ["sexual health", "what is an erection", "condoms"]) assert.strictEqual(classify(q), "topic", q);
  assert.strictEqual(classify("penis dick"), "porn");
  assert.strictEqual(classify("penis"), "porn");
});

test("a passed search keeps its meaning and no context word stays readable", () => {
  const url = "https://www.google.com/search?q=moby+dick+Shaddick&oq=moby+dick&ie=UTF-8";
  const out = pass(url);
  assert.strictEqual(out, "https://www.google.com/search?q=moby+dic%6B+Shaddic%6B&oq=moby+dick&ie=UTF-8");
  assert.strictEqual(new URL(out).searchParams.get("q"), "moby dick Shaddick");
  const yt = pass("https://www.youtube.com/results?search_query=Dick%20Van%20Dyke%22cum%22");
  assert.strictEqual(new URL(yt).searchParams.get("search_query"), 'Dick Van Dyke"cum"');
  assert.doesNotMatch(yt.split("?")[1], new RegExp(thureaAdult.pair.join("|"), "i"));
});

test("a passed search with numbers or stretched words can't be caught again", () => {
  const rules = [new RegExp(`(^|[=+-])(?:${thureaAdult.disguised})([+&-]|$)`, "i"),
    new RegExp(thureaAdult.pair.map(w => w.replace(/[a-z]/g, "$&+")).join("|"), "i")];
  for (const q of ["w3schools", "b2b+sales", "h2o", "fuuuck+you+song", "moby+diiick"]) {
    const out = pass("https://www.google.com/search?q=" + q);
    assert.strictEqual(new URL(out).searchParams.get("q"), q.replace(/\+/g, " "), q);
    for (const r of rules) assert.doesNotMatch(new URL(out).search, r, q);
  }
});

test("JOI, CEI and countdown-style videos are blocked", () => {
  for (const q of ["joi", "JOI video", "cei", "asmr joi", "asmr countdown", "ASMR count down", "countdown asmr girlfriend",
    "cum countdown", "edging countdown", "asmr edging", "jerk off instructions", "gooning", "countdown stroke"])
    assert.strictEqual(classify(q), "porn", q);
});

test("ordinary ASMR and countdowns are not", () => {
  for (const q of ["asmr", "asmr video", "asmr sleep", "asmr tapping girls", "countdown", "countdown timer",
    "new year countdown video", "countdown show", "lawn edging", "edging tool", "jerk chicken", "what a jerk"])
    assert.strictEqual(classify(q), "", q);
});
