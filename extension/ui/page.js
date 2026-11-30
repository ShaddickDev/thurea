// Shared by the full-screen pages (block, lock, family): leaving them in a way that works in
// Chrome and Firefox. Firefox won't let an extension open chrome://newtab/ (or about:newtab),
// so "a new tab page" is a fresh tab in the same place, with this one closed.
"use strict";
globalThis.thureaPage ||= {
  newTab() {
    chrome.tabs.getCurrent(tab => {
      if (!tab) { location.replace("about:blank"); return; }
      chrome.tabs.create({ windowId: tab.windowId, index: tab.index + 1, active: true }, () => chrome.tabs.remove(tab.id));
    });
  },
  // Back where you were (a blocked page replaced itself, so back = the page before it).
  back() {
    if (history.length > 1) history.back();
    else globalThis.thureaPage.newTab();
  },
};
