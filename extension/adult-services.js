// Adult-service advertising sites (escorts, massage, paid hook-ups placed by individuals) that
// are always blocked, on every account, with no setting to open them. Same list as
// policy/adult-services.txt (a test checks). Only ever matched by name: Thurea never visits or
// reads these sites.
globalThis.thureaServices ||= (() => {
  const domains = ["vivastreet.co.uk", "vivastreet.com", "vivastreet.ie", "vivastreet.it", "vivastreet.be",
    "adultwork.com", "massagerepublic.com", "tryst.link", "slixa.com", "eros.com"];
  const isService = host => {
    const h = String(host || "").toLowerCase().replace(/^www\./, "").replace(/\.$/, "");
    return domains.some(d => h === d || h.endsWith("." + d));
  };
  return { domains, isService };
})();
