// Content script for bitbucket.org pages.
//
// On pull request list pages, finds pull request links by their URL structure
// (never by CSS class, which Bitbucket changes between frontend releases) and
// injects an icon-only link (the diffy plugin glyph) to the left of the title
// anchor for each pull request.
//
// On pull request detail and sub-tab pages (overview, diff, commits, etc.),
// parses workspace, repo, and PR id from the browser URL and injects the same
// icon to the left of the PR title in the page header.
//
// In the "Clone this repository" dialog, a "Clone in IntelliJ" card goes between
// the git clone field and the Sourcetree / VS Code cards. Its button asks the
// plugin (through the background script) to clone the repository over SSH into
// the Projects Directory and open it. The dialog is found by its role, the git
// clone field and the visible button labels.
//
// A floating "Diffy sync" button (bottom left, signed-in users only) runs a capture
// and delivery now instead of waiting for the 15 minute timer.
//
// Clicking the icon asks the background service worker to forward the request
// to a running IntelliJ IDE's built-in HTTP server. The icon turns into a
// spinner and goes back to the plugin glyph once the IDE window has opened; the
// content script polls the plugin's open status through the service worker.

// Matches /<workspace>/<repo>/pull-requests/<n> with an optional trailing
// slash. Deliberately skips sub-pages such as /pull-requests/123/diff.
const PR_PATH = /^\/([^/]+)\/([^/]+)\/pull-requests\/(\d+)\/?$/;

// Matches the current PR page and sub-tabs (/overview, /diff, /commits, …).
const PR_DETAIL_PATH = /^\/([^/]+)\/([^/]+)\/pull-requests\/(\d+)/;

const TITLE_SELECTORS = [
  '[data-testid="pr-header"] h1',
  'h1[data-testid="pull-request-title"]',
  '[data-qa="pr-header-title"]',
  "main h1",
  '[role="main"] h1',
];

const LIST_PAGE_HEADING = "Pull requests";

// The plugin glyph, bundled with the extension and exposed via
// web_accessible_resources so a content script can load it by extension URL.
const ICON_URL = chrome.runtime.getURL("icons/icon48.png");
const RETRY_RESET_MS = 4000;

// Loading state of the icon after a click.
const OPEN_POLL_INTERVAL_MS = 1000;
const OPEN_TIMEOUT_MS = 60000;
// A plugin without the open-status endpoint cannot report completion, so the
// spinner runs for this long after the click and then goes away.
const UNSUPPORTED_SPINNER_MS = 3000;
const UNKNOWN_LIMIT = 3;
const SPINNER_COLOR = "#2684ff";
const SVG_NS = "http://www.w3.org/2000/svg";

// The "Clone in IntelliJ" card of the bitbucket.org Clone dialog.
const DIFFY_MARKETPLACE_URL = "https://plugins.jetbrains.com/plugin/35502-diffy--bitbucket-pr-review";
const DIFFY_PURPLE = "#955AE0"; // ActionButtonOutlines.purple() in the plugin
const CLONE_SECTION_SELECTOR = '[data-diffy-clone="1"]';
const CLONE_COMMAND = /^\s*git clone\s+(\S+)/;
const SSH_REMOTE = /^git@(?:ssh\.)?bitbucket\.org:([^/\s]+)\/([^/\s]+?)(?:\.git)?\/?$/;
const HTTPS_REMOTE = /^https:\/\/(?:[^@/\s]+@)?bitbucket\.org\/([^/\s]+)\/([^/\s]+?)(?:\.git)?\/?$/;
const SLUG = /^[A-Za-z0-9._-]+$/;
const THIRD_PARTY_CLONE_LABELS = ["clone in sourcetree", "clone in vs code"];
const CLONE_LABEL = "Clone in IntelliJ";

// The title anchor of a pull request row on list pages. Bitbucket keeps this
// testing attribute stable, unlike its generated css-* class names.
const TITLE_ANCHOR_SELECTOR = 'a[data-qa="pull-request-row-link"]';
const ROW_SELECTOR = '[data-qa="pull-request-row"]';
const FALLBACK_ROW_SELECTOR = 'tr, li, [role="row"]';

function parsePrFromPathname(pathname) {
  const match = pathname.match(PR_DETAIL_PATH);
  if (!match) {
    return null;
  }
  const [, workspace, repo, pr] = match;
  return { workspace, repo, pr };
}

function prKey(workspace, repo, pr) {
  return `${workspace}/${repo}/${pr}`;
}

function isVisible(element) {
  if (!element.isConnected) {
    return false;
  }
  const style = getComputedStyle(element);
  if (style.display === "none" || style.visibility === "hidden") {
    return false;
  }
  const rect = element.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0;
}

function findPrTitleElement() {
  for (const selector of TITLE_SELECTORS) {
    for (const element of document.querySelectorAll(selector)) {
      if (isVisible(element) && element.textContent.trim()) {
        return element;
      }
    }
  }

  for (const h1 of document.querySelectorAll("h1")) {
    if (!isVisible(h1)) {
      continue;
    }
    const text = h1.textContent.replace(/\s+/g, " ").trim();
    if (text && text !== LIST_PAGE_HEADING) {
      return h1;
    }
  }

  return null;
}

// A 16x16 inline SVG arc that rotates. An inline element needs no stylesheet
// and no web-accessible resource, and the Web Animations API is not blocked by
// Bitbucket's content security policy.
function createSpinner() {
  const svg = document.createElementNS(SVG_NS, "svg");
  svg.setAttribute("width", "16");
  svg.setAttribute("height", "16");
  svg.setAttribute("viewBox", "0 0 16 16");
  svg.setAttribute("aria-hidden", "true");
  svg.style.display = "block";

  // r = 6 gives a circumference of about 37.7; 28.3 of it is the 270 degree arc.
  const arc = document.createElementNS(SVG_NS, "circle");
  arc.setAttribute("cx", "8");
  arc.setAttribute("cy", "8");
  arc.setAttribute("r", "6");
  arc.setAttribute("fill", "none");
  arc.setAttribute("stroke", SPINNER_COLOR);
  arc.setAttribute("stroke-width", "2");
  arc.setAttribute("stroke-linecap", "round");
  arc.setAttribute("stroke-dasharray", "28.3 9.4");
  svg.appendChild(arc);

  // Reduced motion slows the rotation instead of removing it, so the loading
  // state stays visible.
  const reduced = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  svg.animate([{ transform: "rotate(0deg)" }, { transform: "rotate(360deg)" }], {
    duration: reduced ? 2400 : 800,
    iterations: Infinity,
  });
  return svg;
}

function sleep(ms) {
  return new Promise((resolve) => window.setTimeout(resolve, ms));
}

function messageOf(error) {
  const invalidated = error && /context invalidated/i.test(error.message || "");
  return invalidated ? "Reload the page" : "Extension is not responding";
}

function createOpenLink(workspace, repo, pr) {
  const defaultTitle = `Open pull request #${pr} in IntelliJ (${workspace}/${repo})`;

  const link = document.createElement("a");
  link.href = "#";
  link.title = defaultTitle;
  link.setAttribute("aria-label", defaultTitle);
  link.style.display = "inline-flex";
  link.style.alignItems = "center";
  link.style.marginRight = "8px";
  link.style.verticalAlign = "middle";
  link.style.lineHeight = "0";
  link.dataset.diffyInjected = "1";

  const icon = document.createElement("img");
  icon.src = ICON_URL;
  icon.alt = "Open in IntelliJ";
  icon.width = 16;
  icon.height = 16;
  icon.style.display = "block";
  icon.style.transition = "opacity 120ms ease";
  link.appendChild(icon);

  let inFlight = false;

  function showSpinner() {
    link.replaceChildren(createSpinner());
    link.setAttribute("aria-busy", "true");
    link.title = `Opening pull request #${pr} in IntelliJ…`;
  }

  // The one place that takes the spinner off the screen, so no code path can
  // leave it running.
  function showIcon(title, opacity) {
    link.replaceChildren(icon);
    link.removeAttribute("aria-busy");
    icon.style.opacity = opacity;
    link.title = title;
  }

  // Lets the user click again right away and puts the default title back after
  // a moment, unless a new open has started in the meantime.
  function finish(resetTitleAfterMs) {
    inFlight = false;
    window.setTimeout(() => {
      if (!inFlight) {
        icon.style.opacity = "1";
        link.title = defaultTitle;
      }
    }, resetTitleAfterMs);
  }

  async function requestOpen() {
    let result;
    try {
      result = await chrome.runtime.sendMessage({
        type: "open",
        workspace,
        repo,
        pr: Number(pr),
      });
    } catch (error) {
      result = { ok: false, message: "IntelliJ not running" };
    }
    if (!result) {
      // sendMessage can resolve to undefined when the worker closed the
      // channel without replying (e.g. it was terminated mid-flight).
      result = { ok: false, message: "IntelliJ not running" };
    }
    return result;
  }

  // Polls the plugin through the service worker until the IDE window has
  // opened. Every message also keeps the worker alive. Resolves to
  // { state } with state one of opened, failed, unsupported, unknown, timeout,
  // detached or error.
  async function waitForOpen(clickedAt) {
    let unknownCount = 0;
    while (true) {
      if (!link.isConnected) {
        return { state: "detached" };
      }
      if (Date.now() - clickedAt >= OPEN_TIMEOUT_MS) {
        return { state: "timeout" };
      }
      await sleep(OPEN_POLL_INTERVAL_MS);

      let reply;
      try {
        reply = await chrome.runtime.sendMessage({
          type: "openStatus",
          workspace,
          repo,
          pr: Number(pr),
        });
      } catch (error) {
        console.warn("[diffy] open status got no reply", error && error.message);
        return { state: "error", message: messageOf(error) };
      }
      if (!reply) {
        return { state: "error", message: "Extension is not responding" };
      }
      console.debug("[diffy] open status", { pr, state: reply.state });

      if (reply.state === "opened" || reply.state === "failed") {
        return { state: reply.state };
      }
      if (reply.state === "unsupported") {
        const remaining = UNSUPPORTED_SPINNER_MS - (Date.now() - clickedAt);
        if (remaining > 0) {
          await sleep(remaining);
        }
        return { state: "unsupported" };
      }
      if (reply.state === "unknown") {
        unknownCount += 1;
        if (unknownCount > UNKNOWN_LIMIT) {
          return { state: "unknown" };
        }
      } else {
        unknownCount = 0;
      }
    }
  }

  link.addEventListener("click", async (event) => {
    event.preventDefault();
    if (inFlight) {
      return;
    }
    inFlight = true;
    const clickedAt = Date.now();
    showSpinner();
    console.info("[diffy] open icon clicked", { pr });

    const result = await requestOpen();
    if (!result.ok) {
      // The open was not accepted, so no IDE notification exists to explain it.
      showIcon(result.message || "Could not open in IntelliJ", "0.5");
      finish(RETRY_RESET_MS);
      return;
    }

    const outcome = await waitForOpen(clickedAt);
    console.info("[diffy] open finished", { pr, state: outcome.state });
    if (outcome.state === "detached") {
      inFlight = false;
      return;
    }
    if (outcome.state === "timeout") {
      showIcon("Still opening. Check IntelliJ.", "1");
      finish(RETRY_RESET_MS);
      return;
    }
    if (outcome.state === "error") {
      showIcon(outcome.message, "0.5");
      finish(RETRY_RESET_MS);
      return;
    }
    if (outcome.state === "failed") {
      // IntelliJ shows a notification that explains the failure, so the icon
      // just goes back to normal.
      showIcon(defaultTitle, "1");
      finish(0);
      return;
    }
    showIcon(`Opened pull request #${pr} in IntelliJ`, "1");
    finish(RETRY_RESET_MS);
  });

  return link;
}

function addPullRequestTitleLink() {
  const context = parsePrFromPathname(location.pathname);
  if (!context) {
    return;
  }

  const { workspace, repo, pr } = context;
  const key = prKey(workspace, repo, pr);

  const title = findPrTitleElement();
  if (!title) {
    return;
  }

  const existing = title.querySelector('[data-diffy-injected="1"]');
  if (existing) {
    if (existing.dataset.diffyPrKey === key) {
      return;
    }
    existing.remove();
  }

  const link = createOpenLink(workspace, repo, pr);
  link.dataset.diffyPrKey = key;
  title.prepend(link);
}

// Picks the anchor the icon goes in front of: the row's title anchor, else
// the anchor with the most text that is not just "#123", else the first one.
function pickTitleAnchor(anchors) {
  const marked = anchors.find((anchor) => anchor.matches(TITLE_ANCHOR_SELECTOR));
  if (marked) {
    return marked;
  }
  let best = null;
  let bestLength = 0;
  for (const anchor of anchors) {
    const text = anchor.textContent.replace(/\s+/g, " ").trim();
    if (!text || /^#\d+$/.test(text)) {
      continue;
    }
    if (text.length > bestLength) {
      best = anchor;
      bestLength = text.length;
    }
  }
  return best || anchors[0];
}

// True when the row that holds the anchor already shows an icon for this PR,
// for example when the title anchor was rendered after another anchor of the
// same row had been handled in an earlier pass.
function rowHasLink(anchor, key) {
  const row = anchor.closest(ROW_SELECTOR) || anchor.closest(FALLBACK_ROW_SELECTOR) || anchor.parentElement;
  if (!row) {
    return false;
  }
  for (const existing of row.querySelectorAll('[data-diffy-injected="1"]')) {
    if (existing.dataset.diffyPrKey === key) {
      return true;
    }
  }
  return false;
}

function addLinks() {
  if (parsePrFromPathname(location.pathname)) {
    return;
  }

  // Group the anchors of this pass per pull request: a single row can hold
  // several anchors to the same PR (title, number, avatar), and the icon goes
  // in front of one of them only.
  const groups = new Map();

  for (const anchor of document.querySelectorAll('a[href*="/pull-requests/"]')) {
    if (anchor.dataset.diffy || anchor.dataset.diffyInjected) {
      continue;
    }

    let pathname;
    try {
      pathname = new URL(anchor.href).pathname;
    } catch (error) {
      continue;
    }

    const match = pathname.match(PR_PATH);
    if (!match) {
      continue;
    }

    // Mark before injecting so a re-entrant observer callback cannot
    // double-process this anchor.
    anchor.dataset.diffy = "1";

    const [, workspace, repo, pr] = match;
    const key = prKey(workspace, repo, pr);
    let group = groups.get(key);
    if (!group) {
      group = { workspace, repo, pr, anchors: [] };
      groups.set(key, group);
    }
    group.anchors.push(anchor);
  }

  for (const [key, group] of groups) {
    const target = pickTitleAnchor(group.anchors);
    if (rowHasLink(target, key)) {
      continue;
    }
    const link = createOpenLink(group.workspace, group.repo, group.pr);
    link.dataset.diffyPrKey = key;
    target.before(link);
  }
}

// ---- Sync button ----------------------------------------------------------
//
// A floating "Diffy sync" button at the bottom left of every bitbucket.org page,
// shown only while the user is signed in. Clicking it asks the service worker to
// capture and deliver now, which also restarts the 15 minute timer.

const SYNC_HOST_SELECTOR = '[data-diffy-sync="1"]';
const SIGNED_IN_TTL_MS = 5 * 60 * 1000;
const SYNC_REPLY_TIMEOUT_MS = 60000;
const SYNC_LABEL = "Diffy sync";

let signedIn = false;
let signedInCheckedAt = 0;
let signedInCheck = null;

async function checkSignedIn() {
  let status = null;
  try {
    const response = await fetch("/!api/2.0/user", {
      credentials: "include",
      headers: { accept: "application/json", "x-requested-with": "XMLHttpRequest" },
    });
    status = response.status;
    if (!response.ok) {
      return false;
    }
    const body = await response.json();
    return Boolean(body) && typeof body.uuid === "string";
  } catch (error) {
    return false;
  } finally {
    console.debug("[diffy] signed-in check", { status });
  }
}

// Resolves the cached sign-in state, re-checking at most every SIGNED_IN_TTL_MS.
async function isSignedIn(force) {
  if (!force && signedInCheckedAt > 0 && Date.now() - signedInCheckedAt < SIGNED_IN_TTL_MS) {
    return signedIn;
  }
  if (!signedInCheck) {
    signedInCheck = checkSignedIn()
      .then((result) => {
        signedIn = result;
        signedInCheckedAt = Date.now();
        return result;
      })
      .finally(() => {
        signedInCheck = null;
      });
  }
  return signedInCheck;
}

function removeSyncButton() {
  for (const host of document.querySelectorAll(SYNC_HOST_SELECTOR)) {
    host.remove();
  }
}

function createSyncButton() {
  const host = document.createElement("div");
  host.dataset.diffySync = "1";
  host.style.cssText =
    "all: initial; position: fixed; left: 12px; bottom: 12px; z-index: 2147483647;";
  const shadow = host.attachShadow({ mode: "closed" });

  const style = document.createElement("style");
  style.textContent = `
    button {
      display: inline-flex; align-items: center; gap: 6px;
      font: 12px/1 system-ui, -apple-system, "Segoe UI", sans-serif;
      padding: 6px 10px; color: #172b4d; background: #f4f5f7;
      border: 1px solid #c1c7d0; border-radius: 14px; cursor: pointer;
      box-shadow: 0 1px 4px rgba(9, 30, 66, 0.25);
    }
    button:hover { background: #ebecf0; }
    button:focus-visible { outline: 2px solid #0052cc; outline-offset: 2px; }
    button[disabled] { opacity: 0.6; cursor: default; }
    img { display: block; width: 16px; height: 16px; }
  `;

  const button = document.createElement("button");
  button.type = "button";
  const defaultTitle = "Sync Diffy now (otherwise every 15 minutes)";
  button.title = defaultTitle;
  button.setAttribute("aria-label", defaultTitle);

  const icon = document.createElement("img");
  icon.src = ICON_URL;
  icon.alt = "";
  const label = document.createElement("span");
  label.textContent = SYNC_LABEL;
  button.append(icon, label);
  shadow.append(style, button);

  let inFlight = false;

  function showResult(text, title) {
    label.textContent = text;
    button.title = title;
    window.setTimeout(() => {
      inFlight = false;
      button.disabled = false;
      button.removeAttribute("aria-busy");
      label.textContent = SYNC_LABEL;
      button.title = defaultTitle;
    }, RETRY_RESET_MS);
  }

  button.addEventListener("click", async () => {
    if (inFlight) {
      return;
    }
    inFlight = true;
    button.disabled = true;
    button.setAttribute("aria-busy", "true");
    label.textContent = "Syncing…";
    console.info("[diffy] sync button clicked");

    let result;
    try {
      result = await Promise.race([
        chrome.runtime.sendMessage({ type: "syncNow" }),
        new Promise((resolve) => window.setTimeout(() => resolve(null), SYNC_REPLY_TIMEOUT_MS)),
      ]);
    } catch (error) {
      console.warn("[diffy] syncNow got no reply", error && error.message);
      const invalidated = error && /context invalidated/i.test(error.message || "");
      result = { ok: false, message: invalidated ? "Reload the page" : "Extension is not responding" };
    }
    if (!result) {
      result = { ok: false, message: "Extension is not responding" };
    }

    if (result.ok) {
      showResult("Synced", "Synced just now");
      return;
    }
    console.warn("[diffy] sync failed", { state: result.state, message: result.message });
    showResult("Sync failed", result.message || "Sync failed");
    if (result.message === "Not signed in to Bitbucket") {
      signedIn = false;
      signedInCheckedAt = 0;
      removeSyncButton();
    }
  });

  return host;
}

async function ensureSyncButton() {
  if (window.top !== window) {
    return;
  }
  let allowed;
  try {
    allowed = await isSignedIn(false);
  } catch (error) {
    allowed = false;
  }
  const existing = document.querySelector(SYNC_HOST_SELECTOR);
  if (!allowed) {
    if (existing) {
      removeSyncButton();
    }
    return;
  }
  if (!existing && document.body) {
    document.body.append(createSyncButton());
  }
}

// "Clone in IntelliJ" card of the Clone dialog. Like the rest of this file it relies
// on roles, input values and visible button text only, never on css-* class names.

function normalizedText(element) {
  return (element.textContent || "").toLowerCase().replace(/\s+/g, " ").trim();
}

function isVisible(element) {
  return element.getClientRects().length > 0;
}

// Returns the element the card is inserted after: the row of the git clone field.
// When the Sourcetree / VS Code buttons are present, it is the largest ancestor of
// the field that does not contain them, so the card lands between the field and
// the two cards. Otherwise it is the field's row, found by walking up single-child
// wrappers.
function findCloneInputRow(dialog, input) {
  const thirdParty = Array.from(dialog.querySelectorAll("a, button")).filter((element) =>
    THIRD_PARTY_CLONE_LABELS.includes(normalizedText(element)),
  );
  let node = input;
  if (thirdParty.length > 0) {
    while (
      node.parentElement &&
      node.parentElement !== dialog &&
      dialog.contains(node.parentElement) &&
      !thirdParty.some((button) => node.parentElement.contains(button))
    ) {
      node = node.parentElement;
    }
    return node;
  }
  while (
    node.parentElement &&
    node.parentElement !== dialog &&
    dialog.contains(node.parentElement) &&
    node.parentElement.childElementCount === 1
  ) {
    node = node.parentElement;
  }
  return node;
}

function findCloneDialogs() {
  const found = [];
  const seen = new Set();
  for (const dialog of document.querySelectorAll('[role="dialog"], [aria-modal="true"]')) {
    if (seen.has(dialog) || !isVisible(dialog)) {
      continue;
    }
    seen.add(dialog);
    const input = Array.from(dialog.querySelectorAll("input, textarea")).find((field) =>
      CLONE_COMMAND.test(field.value || ""),
    );
    if (!input) {
      continue;
    }
    found.push({ dialog, input, inputRow: findCloneInputRow(dialog, input) });
  }
  return found;
}

// Reads the workspace and repository from the git clone URL, falling back to the
// first two path segments of the page. Returns null unless both are plain slugs.
function parseCloneTarget(input) {
  const command = CLONE_COMMAND.exec(input.value || "");
  if (!command) {
    return null;
  }
  const remote = SSH_REMOTE.exec(command[1]) || HTTPS_REMOTE.exec(command[1]);
  let workspace = remote ? remote[1] : null;
  let repo = remote ? remote[2] : null;
  if (!remote) {
    const segments = location.pathname.split("/").filter(Boolean);
    workspace = segments[0] || null;
    repo = segments[1] || null;
  }
  const valid = (slug) => typeof slug === "string" && SLUG.test(slug) && slug !== "." && slug !== "..";
  return valid(workspace) && valid(repo) ? { workspace, repo } : null;
}

function createCloneSection(target) {
  const host = document.createElement("div");
  host.dataset.diffyClone = "1";
  host.dataset.diffyRepoKey = `${target.workspace}/${target.repo}`;
  // No "all: initial": the card inherits the modal's font and color.
  host.style.cssText = "display: block; margin-top: 16px;";
  const shadow = host.attachShadow({ mode: "closed" });

  const style = document.createElement("style");
  style.textContent = `
    .card {
      border: 1px solid var(--ds-border, #dfe1e6); border-radius: var(--ds-border-radius, 3px);
      padding: 16px 24px; color: var(--ds-text, #172b4d); font: inherit;
    }
    p { margin: 0 0 16px; }
    a { color: var(--ds-link, #0c66e4); text-decoration: none; }
    a:hover { text-decoration: underline; }
    button {
      display: inline-flex; align-items: center; gap: 6px;
      background: var(--ds-background-neutral-subtle, transparent); border: 1px solid ${DIFFY_PURPLE};
      border-radius: var(--ds-border-radius, 3px); color: var(--ds-text, #172b4d);
      padding: 6px 12px; font: inherit; cursor: pointer;
    }
    button:hover { background: var(--ds-background-neutral-subtle-hovered, #091e420f); }
    button:focus-visible { outline: 2px solid var(--ds-border-focused, #388bff); outline-offset: 2px; }
    button[disabled] { opacity: 0.5; cursor: not-allowed; }
    .status { margin: 8px 0 0; color: var(--ds-text-subtle, #44546f); font-size: 0.875em; }
  `;

  const card = document.createElement("div");
  card.className = "card";

  const text = document.createElement("p");
  const link = document.createElement("a");
  link.textContent = "Diffy";
  link.href = DIFFY_MARKETPLACE_URL;
  link.target = "_blank";
  link.rel = "noopener noreferrer";
  text.append(link, document.createTextNode(" is a free Git plugin for IntelliJ and Bitbucket."));

  const button = document.createElement("button");
  button.type = "button";
  button.textContent = CLONE_LABEL;
  const defaultTitle = `Clone ${target.workspace}/${target.repo} into your Projects Directory and open it in IntelliJ`;
  button.title = defaultTitle;

  const status = document.createElement("p");
  status.className = "status";
  status.setAttribute("role", "status");
  status.setAttribute("aria-live", "polite");
  status.hidden = true;

  card.append(text, button, status);
  shadow.append(style, card);

  function showStatus(message) {
    status.textContent = message || "";
    status.hidden = !message;
  }

  function disable(message) {
    button.disabled = true;
    button.title = message;
    showStatus(message);
  }

  function applyInfo(info) {
    if (!info || info.ideFound === false) {
      disable((info && info.message) || "Start IntelliJ with the Diffy plugin to clone from here.");
      return;
    }
    if (info.workspace === null || info.workspace === undefined) {
      disable("Set a workspace in the Diffy plugin to clone from here.");
      return;
    }
    if (typeof info.workspace === "string" && info.workspace.toLowerCase() !== target.workspace.toLowerCase()) {
      disable(`Diffy is set up for the ${info.workspace} workspace.`);
      return;
    }
    if (info.projectsDirectorySet === false) {
      disable("Set a Projects Directory in Diffy to clone from here.");
      return;
    }
    button.disabled = false;
    button.title = defaultTitle;
    showStatus("");
  }

  (async () => {
    try {
      applyInfo(await chrome.runtime.sendMessage({ type: "cloneInfo" }));
    } catch (error) {
      console.debug("[diffy] clone info failed", error && error.message);
      disable(messageOf(error));
    }
  })();

  function restoreLabel() {
    button.replaceChildren(document.createTextNode(CLONE_LABEL));
    button.removeAttribute("aria-busy");
  }

  let inFlight = false;
  button.addEventListener("click", async () => {
    if (inFlight || button.disabled) {
      return;
    }
    inFlight = true;
    console.info("[diffy] clone in IntelliJ clicked", { repo: target.repo });
    button.replaceChildren(createSpinner(), document.createTextNode("Cloning…"));
    button.setAttribute("aria-busy", "true");
    button.disabled = true;
    showStatus("");

    let result;
    try {
      result = await chrome.runtime.sendMessage({ type: "clone", workspace: target.workspace, repo: target.repo });
    } catch (error) {
      console.warn("[diffy] clone got no reply", error && error.message);
      result = { ok: false, message: messageOf(error) };
    }
    restoreLabel();
    if (result && result.ok) {
      showStatus("Cloning started. Check IntelliJ.");
      // Keep the button off for a while to discourage a double click.
      window.setTimeout(() => {
        inFlight = false;
        button.disabled = false;
      }, RETRY_RESET_MS);
      return;
    }
    console.warn("[diffy] clone failed", { message: result && result.message });
    showStatus((result && result.message) || "Could not clone. Check IntelliJ.");
    inFlight = false;
    button.disabled = false;
  });

  return host;
}

function addCloneSections() {
  if (window.top !== window) {
    return;
  }
  try {
    for (const { dialog, input, inputRow } of findCloneDialogs()) {
      const target = parseCloneTarget(input);
      if (!target) {
        console.debug("[diffy] clone section: the dialog is not for a Bitbucket repository");
        continue;
      }
      const key = `${target.workspace}/${target.repo}`;
      const existing = dialog.querySelector(CLONE_SECTION_SELECTOR);
      if (existing && existing.dataset.diffyRepoKey === key) {
        continue;
      }
      if (existing) {
        existing.remove();
      }
      inputRow.after(createCloneSection(target));
    }
  } catch (error) {
    console.debug("[diffy] clone section", error && error.message);
  }
}

// Bitbucket is a single-page app; rows load after the initial render. Coalesce
// observer callbacks with requestAnimationFrame so a burst of DOM mutations
// triggers at most one injection pass per frame.
let scheduled = false;

function scheduleAddLinks() {
  if (scheduled) {
    return;
  }
  scheduled = true;
  window.requestAnimationFrame(() => {
    scheduled = false;
    addPullRequestTitleLink();
    addLinks();
    addCloneSections();
    ensureSyncButton();
  });
}

function installNavigationHooks() {
  window.addEventListener("popstate", scheduleAddLinks);
  for (const method of ["pushState", "replaceState"]) {
    const original = history[method].bind(history);
    history[method] = (...args) => {
      original(...args);
      scheduleAddLinks();
    };
  }
}

addPullRequestTitleLink();
addLinks();
addCloneSections();
ensureSyncButton();
installNavigationHooks();
document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible") {
    isSignedIn(true).then(ensureSyncButton);
  }
});
new MutationObserver(scheduleAddLinks).observe(document.body, {
  childList: true,
  subtree: true,
});
