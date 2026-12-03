// Identity and age verification pages: never blocked, blurred or learned as adult, on any
// account. Same list as policy/identity-verification.txt (a test checks). Only the verification
// address is listed (id2.onlyfans.com), never the site that asked for the check.
globalThis.thureaVerify ||= (() => {
  const domains = ["id2.onlyfans.com", "yoti.com", "ondato.com", "veriff.com", "veriff.me", "onfido.com", "jumio.com",
    "netverify.com", "withpersona.com", "sumsub.com", "incode.com", "idnow.io", "idnow.de", "au10tix.com", "verifymy.io",
    "agechecked.com", "idenfy.com", "shuftipro.com"];
  const isVerify = host => {
    const h = String(host || "").toLowerCase().replace(/^www\./, "").replace(/\.$/, "");
    return !!h && domains.some(d => h === d || h.endsWith("." + d));
  };
  return { domains, isVerify };
})();
