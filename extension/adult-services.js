// Adult-service advertising sites (escorts, massage, paid hook-ups placed by individuals) that
// an adult's account may visit once an adult opts in (off by default; their buddy is told). Same list as policy/adult-services.txt (a test checks).
// Only ever matched by name: Thurea never visits or reads these sites.
//
// They are let through only when Thurea's family helper has said this browser profile belongs
// to an adult (family.js sets familyAdult). A child's account, or a browser with no helper to
// ask, keeps blocking them: every layer of the porn blocker applies as before.
globalThis.thureaServices ||= (() => {
  const domains = ["vivastreet.co.uk", "vivastreet.com", "vivastreet.ie", "vivastreet.it", "vivastreet.be",
    "adultwork.com", "massagerepublic.com", "tryst.link", "slixa.com", "eros.com"];
  const isService = host => {
    const h = String(host || "").toLowerCase().replace(/^www\./, "").replace(/\.$/, "");
    return domains.some(d => h === d || h.endsWith("." + d));
  };
  return { domains, isService };
})();
