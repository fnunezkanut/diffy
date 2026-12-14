// Background event page (Manifest V3, Firefox).
//
// Discovers the port of a running IntelliJ IDE that has the diffy plugin
// installed (the IDE built-in server uses the next free port in 63342-63361),
// caches it for the browser session, and forwards "open" requests from the
// content script as a POST to the plugin's REST endpoint. The same path serves the
// "Clone in IntelliJ" card of the bitbucket.org Clone dialog: "cloneInfo" tells
// the card whether it can work, "clone" posts to /api/diffy/clone.
//
// The request must originate here, in the background page, rather than from the
// page: content scripts use the page origin, which the IDE does not accept.
//
// The scripts lib/log.js, lib/snapshot.js and capture.js are loaded before this
// file by "background.scripts" in manifest.json (Firefox has no importScripts in
// event pages). They define globalThis.DiffyLog, globalThis.DiffySnapshot (pure
// logic) and globalThis.DiffyCapture (the 15 minute capture and delivery job).

const log = globalThis.DiffyLog;

const PORTS = Array.from({ length: 20 }, (_, i) => 63342 + i); // 63342-63361
const PING_TIMEOUT_MS = 300;

function endpointUrl(port) {
  return `http://127.0.0.1:${port}/api/diffy/open`;
}

// Returns the parsed ping reply only for a port answering with this plugin's
// ping response (so other JetBrains IDEs in the same range are skipped), else
// null. The reply carries the configured workspace slug for this extension.
async function pingInfo(port) {
  try {
    const response = await fetch(endpointUrl(port), {
      signal: AbortSignal.timeout(PING_TIMEOUT_MS),
    });
    if (!response.ok) {
      log.debug("ping", "Port answered with an HTTP error", { port, status: response.status });
      return null;
    }
    const body = await response.json();
    if (!body || body.plugin !== "diffy") {
      log.debug("ping", "Port is not the diffy plugin", { port });
      return null;
    }
    if (Object.prototype.hasOwnProperty.call(body, "workspace")) {
      body.originRecognized = true;
    } else {
      // The browser may omit the Origin header on GET requests covered by host
      // permissions, so the ping cannot identify this extension. Ask again
      // over POST, which does carry the Origin header.
      const result = await fetchWorkspace(port);
      if (result) {
        if (result.workspace) {
          body.workspace = result.workspace;
        }
        if (typeof result.projectsDirectorySet === "boolean") {
          body.projectsDirectorySet = result.projectsDirectorySet;
        }
        body.originRecognized = result.recognized;
        if (result.endpointMissing) {
          body.pluginOutdated = true;
        }
      }
    }
    const workspaceReported = Boolean(body.workspace);
    const projectsDirectorySet = typeof body.projectsDirectorySet === "boolean" ? body.projectsDirectorySet : null;
    log.info("ping", "Found a diffy IDE", { port, version: body.version, workspaceReported, projectsDirectorySet });
    if (!workspaceReported) {
      log.warn("ping", "Ping reply has no workspace", {
        port,
        extensionId: chrome.runtime.id,
        originRecognized: body.originRecognized,
        hint:
          body.originRecognized === false
            ? "IntelliJ did not recognize this extension ID; update the Diffy plugin"
            : "No workspace is configured in the Diffy plugin settings",
      });
    }
    return body;
  } catch (error) {
    log.debug("ping", "Ping failed", { port, reason: error && error.name });
    return null;
  }
}

// Asks POST /api/diffy/workspace and returns
//   { recognized: true, workspace: "<slug>", projectsDirectorySet }  workspace configured,
//   { recognized: true, workspace: null, projectsDirectorySet }      recognized, none configured,
// where projectsDirectorySet is a boolean, or null for a plugin that does not send it,
//   { recognized: false, workspace: null }     IDE did not recognize this extension,
//   { endpointMissing: true, recognized: false, workspace: null }  plugin without the endpoint (404),
// or null on any other HTTP error, timeout, or non-JSON reply.
async function fetchWorkspace(port) {
  try {
    const response = await fetch(`http://127.0.0.1:${port}/api/diffy/workspace`, {
      method: "POST",
      signal: AbortSignal.timeout(PING_TIMEOUT_MS),
    });
    if (response.status === 404) {
      log.debug("ping", "Workspace endpoint is missing, the plugin is outdated", { port, status: response.status });
      return { endpointMissing: true, recognized: false, workspace: null };
    }
    if (!response.ok) {
      log.debug("ping", "Workspace request answered with an HTTP error", { port, status: response.status });
      return null;
    }
    const body = await response.json();
    if (!body || body.plugin !== "diffy") {
      return null;
    }
    if (!Object.prototype.hasOwnProperty.call(body, "workspace")) {
      return { recognized: false, workspace: null };
    }
    const workspace = typeof body.workspace === "string" && body.workspace ? body.workspace : null;
    const projectsDirectorySet = typeof body.projectsDirectorySet === "boolean" ? body.projectsDirectorySet : null;
    return { recognized: true, workspace, projectsDirectorySet };
  } catch (error) {
    log.debug("ping", "Workspace request failed", { port, reason: error && error.name });
    return null;
  }
}

async function getCachedPort() {
  try {
    const stored = await chrome.storage.session.get("port");
    return stored.port;
  } catch (error) {
    log.debug("port", "Could not read the cached port", { reason: error && error.name });
    return undefined;
  }
}

async function setCachedPort(port) {
  try {
    await chrome.storage.session.set({ port });
  } catch (error) {
    // A storage failure only costs us a rescan next time.
    log.debug("port", "Could not cache the port", { reason: error && error.name });
  }
}

async function clearCachedPort() {
  try {
    await chrome.storage.session.remove("port");
  } catch (error) {
    // A stale value will be revalidated by ping on the next lookup.
    log.debug("port", "Could not clear the cached port", { reason: error && error.name });
  }
}

// Returns { port, info } for the running IDE (info is the ping reply), or null.
async function findIde() {
  const cached = await getCachedPort();
  if (cached) {
    const info = await pingInfo(cached);
    if (info) {
      log.debug("port", "Cached port still answers", { port: cached });
      return { port: cached, info };
    }
    log.debug("port", "Cached port no longer answers", { port: cached });
    await clearCachedPort();
  }

  const startedAt = Date.now();
  log.info("port", "Scanning ports 63342-63361");
  for (const port of PORTS) {
    const info = await pingInfo(port);
    if (info) {
      await setCachedPort(port);
      return { port, info };
    }
  }
  log.warn("port", "No diffy IDE answered on ports 63342-63361", {
    elapsedMs: Date.now() - startedAt,
    hint: "Is the IDE running with the built-in server enabled and the diffy plugin installed?",
  });
  return null;
}

async function findPort() {
  const ide = await findIde();
  return ide ? ide.port : null;
}

const capture = DiffyCapture.createCapture({ findIde, clearCachedPort, log });

log.info("worker", "Service worker started", {
  extensionVersion: chrome.runtime.getManifest().version,
  extensionId: chrome.runtime.id,
  expectedOrigin: new URL(chrome.runtime.getURL("/")).origin,
});

// Log a hint when the user has not granted the host permissions.
hostPermissionsGranted()
  .then((granted) => {
    if (!granted) {
      log.warn("permissions", "Host permissions not granted", {
        hint: "Grant access in about:addons > Diffy > Permissions",
      });
    }
  })
  .catch(logFailure("permissions", "Could not check the host permissions"));

// Listeners must be registered synchronously at top level, or a wake-up event
// can be missed. Alarms can be dropped on browser restart, hence every entry
// point calls ensureAlarm.
function logFailure(scope, message) {
  return (error) => log.error(scope, message, { reason: error && error.message });
}

chrome.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === DiffyCapture.CAPTURE_ALARM) {
    log.info("alarm", "Capture alarm fired", { scheduledTime: alarm.scheduledTime });
    capture.runCycle({ trigger: "alarm" }).catch(logFailure("alarm", "Capture cycle failed"));
  }
});
chrome.runtime.onInstalled.addListener(() => {
  log.info("worker", "onInstalled");
  capture.ensureAlarm().catch(logFailure("alarm", "Could not ensure the alarm"));
});
chrome.runtime.onStartup.addListener(() => {
  log.info("worker", "onStartup");
  capture.ensureAlarm().catch(logFailure("alarm", "Could not ensure the alarm"));
  // One delivery attempt on browser start for a snapshot cached while the IDE was down.
  capture.deliver().catch(logFailure("deliver", "Startup delivery failed"));
});
capture.ensureAlarm().catch(logFailure("alarm", "Could not ensure the alarm"));

async function openPullRequest(msg) {
  const startedAt = Date.now();
  log.info("open", "Open requested", { workspace: msg.workspace, repo: msg.repo, pr: msg.pr });
  const port = await findPort();
  if (!port) {
    log.warn("open", "IntelliJ not running");
    return { ok: false, message: "IntelliJ not running" };
  }

  try {
    const response = await fetch(endpointUrl(port), {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      // Forward only the three contract fields, never the raw message.
      body: JSON.stringify({
        workspace: msg.workspace,
        repo: msg.repo,
        pr: msg.pr,
      }),
    });
    const body = await response.json();
    log.info("open", "Open answered", {
      port,
      status: response.status,
      replyStatus: typeof body.status === "string" ? body.status : null,
      elapsedMs: Date.now() - startedAt,
    });
    return {
      ok: body.status === "accepted",
      message: body.message ?? body.status,
    };
  } catch (error) {
    // The IDE may have been quit between the ping and the POST; drop the cache
    // so the next click rescans.
    log.warn("open", "IntelliJ not reachable", { port, reason: error && error.name });
    await clearCachedPort();
    return { ok: false, message: "IntelliJ not reachable" };
  }
}

function isSlug(value) {
  return typeof value === "string" && /^[A-Za-z0-9._-]+$/.test(value) && value !== "." && value !== "..";
}

// Firefox treats host permissions as optional: the user has to grant them.
async function hostPermissionsGranted() {
  try {
    return await chrome.permissions.contains({ origins: ["http://127.0.0.1/*", "https://bitbucket.org/*"] });
  } catch (error) {
    return false;
  }
}

const IDE_NOT_RUNNING_MESSAGE = "Start IntelliJ with the Diffy plugin to clone from here.";

// Tells the Clone dialog card whether it can work: { ideFound, workspace, projectsDirectorySet, message }.
// workspace is the configured slug or null; projectsDirectorySet is a boolean, or null for a plugin that does
// not report it. message explains why the button must stay disabled when there is no IDE. Never throws.
async function cloneInfo() {
  try {
    if (!(await hostPermissionsGranted())) {
      log.info("clone", "Host permissions are missing");
      return {
        ideFound: false,
        workspace: null,
        projectsDirectorySet: null,
        message: "Allow Diffy to access 127.0.0.1 in about:addons.",
      };
    }
    const ide = await findIde();
    if (!ide) {
      log.info("clone", "No IDE for the clone card", { ideFound: false });
      return { ideFound: false, workspace: null, projectsDirectorySet: null, message: IDE_NOT_RUNNING_MESSAGE };
    }
    const workspace = ide.info.workspace || null;
    const projectsDirectorySet =
      typeof ide.info.projectsDirectorySet === "boolean" ? ide.info.projectsDirectorySet : null;
    log.info("clone", "IDE found for the clone card", { ideFound: true, workspaceReported: Boolean(workspace) });
    return { ideFound: true, workspace, projectsDirectorySet, message: null };
  } catch (error) {
    log.warn("clone", "Could not read the clone info", { reason: error && error.name });
    return { ideFound: false, workspace: null, projectsDirectorySet: null, message: IDE_NOT_RUNNING_MESSAGE };
  }
}

// Asks the plugin to clone a repository over SSH (POST /api/diffy/clone). Fire and forget: the reply only says
// whether the plugin accepted the request; the outcome is shown by IntelliJ notifications.
async function cloneRepository(msg) {
  const startedAt = Date.now();
  log.info("clone", "Clone requested", { workspace: msg.workspace, repo: msg.repo });
  const port = await findPort();
  if (!port) {
    log.warn("clone", "IntelliJ not running");
    return { ok: false, message: "IntelliJ not running" };
  }

  try {
    const response = await fetch(`http://127.0.0.1:${port}/api/diffy/clone`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      // Forward only the two contract fields, never the raw message.
      body: JSON.stringify({ workspace: msg.workspace, repo: msg.repo }),
    });
    if (response.status === 404) {
      log.info("clone", "Clone endpoint is missing, the plugin is outdated", {
        port,
        status: response.status,
        elapsedMs: Date.now() - startedAt,
      });
      return { ok: false, message: "Update the Diffy plugin to 1.21.0 or newer" };
    }
    const body = await response.json();
    log.info("clone", "Clone answered", {
      port,
      status: response.status,
      replyStatus: typeof body.status === "string" ? body.status : null,
      elapsedMs: Date.now() - startedAt,
    });
    return {
      ok: body.status === "accepted",
      message: body.message ?? body.status,
    };
  } catch (error) {
    // The IDE may have been quit between the ping and the POST; drop the cache so the next click rescans.
    log.warn("clone", "IntelliJ not reachable", { port, reason: error && error.name });
    await clearCachedPort();
    return { ok: false, message: "IntelliJ not reachable" };
  }
}

const OPEN_STATUS_TIMEOUT_MS = 2000;
const OPEN_STATES = new Set(["opening", "opened", "failed", "unknown"]);

// Asks the plugin how an accepted open is going (POST /api/diffy/open-status).
// The content script polls this while the icon shows a spinner. Replies
// { state } with state one of opening, opened, failed, unknown, or unsupported
// for a plugin older than 1.15.0 that has no such endpoint (404).
async function openStatus(msg) {
  const port = await findPort();
  if (!port) {
    return { state: "failed", message: "IntelliJ not running" };
  }

  try {
    const response = await fetch(`http://127.0.0.1:${port}/api/diffy/open-status`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      // Forward only the three contract fields, never the raw message.
      body: JSON.stringify({
        workspace: msg.workspace,
        repo: msg.repo,
        pr: msg.pr,
      }),
      signal: AbortSignal.timeout(OPEN_STATUS_TIMEOUT_MS),
    });
    if (response.status === 404) {
      log.debug("open", "Open status endpoint is missing, the plugin is outdated", { port });
      return { state: "unsupported" };
    }
    if (!response.ok) {
      log.debug("open", "Open status answered with an HTTP error", { port, status: response.status });
      return { state: "failed", message: "IntelliJ not reachable" };
    }
    const body = await response.json();
    const state = body && OPEN_STATES.has(body.status) ? body.status : "unknown";
    // The content script stops polling after opened or failed, so those log once per open.
    if (state === "opened" || state === "failed") {
      log.info("open", "Open finished", { port, pr: msg.pr, state });
    } else {
      log.debug("open", "Open status polled", { port, pr: msg.pr, state });
    }
    return { state, message: body && body.message ? body.message : null };
  } catch (error) {
    // The IDE may have been quit meanwhile; drop the cache so the next click rescans.
    log.warn("open", "IntelliJ not reachable for the open status", { port, reason: error && error.name });
    await clearCachedPort();
    return { state: "failed", message: "IntelliJ not reachable" };
  }
}

chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  log.debug("message", "Received a message", { type: msg && msg.type });
  if (msg && msg.type === "syncNow") {
    // The floating button on bitbucket.org pages: capture and deliver now, restart the 15 minute timer.
    (async () => {
      reply(await capture.syncNow());
    })().catch((error) => {
      log.error("sync", "Manual sync failed", { reason: error && error.message });
      reply({ ok: false, state: "error", message: "Sync failed" });
    });
    return true;
  }
  if (msg && msg.type === "getLog") {
    log.getEntries().then(reply).catch(() => reply([]));
    return true;
  }
  if (msg && msg.type === "clearLog") {
    log.clear().then(() => reply(true)).catch(() => reply(false));
    return true;
  }
  if (msg && msg.type === "captureNow") {
    // Debug hook: runs one cycle now and reports the status record. Takes no parameters.
    (async () => {
      await capture.runCycle({ force: true, trigger: "manual" });
      await capture.deliver();
      const stored = await chrome.storage.local.get(DiffyCapture.STATUS_KEY);
      reply(stored[DiffyCapture.STATUS_KEY] || null);
    })().catch((error) => {
      log.error("capture", "captureNow failed", { reason: error && error.message });
      reply(null);
    });
    return true;
  }
  if (msg && msg.type === "openStatus") {
    // The icon spinner on bitbucket.org pages: has the IDE window opened yet?
    (async () => {
      reply(await openStatus(msg));
    })().catch((error) => {
      log.error("open", "Open status failed", { reason: error && error.message });
      reply({ state: "failed", message: "IntelliJ not reachable" });
    });
    return true;
  }
  if (msg && msg.type === "cloneInfo") {
    // The Clone dialog card on bitbucket.org: is an IDE with Diffy running, and is it set up for this repository?
    (async () => {
      reply(await cloneInfo());
    })().catch((error) => {
      log.error("clone", "Clone info failed", { reason: error && error.message });
      reply({ ideFound: false, workspace: null, projectsDirectorySet: null, message: IDE_NOT_RUNNING_MESSAGE });
    });
    return true;
  }
  if (msg && msg.type === "clone") {
    // The "Clone in IntelliJ" button of the Clone dialog card.
    if (!isSlug(msg.workspace) || !isSlug(msg.repo)) {
      reply({ ok: false, message: "Not a Bitbucket repository" });
      return false;
    }
    (async () => {
      reply(await cloneRepository(msg));
    })().catch((error) => {
      log.error("clone", "Clone failed", { reason: error && error.message });
      reply({ ok: false, message: "Could not clone" });
    });
    return true;
  }
  if (!msg || msg.type !== "open") {
    return false;
  }
  (async () => {
    reply(await openPullRequest(msg));
  })();
  // Keep the reply channel open for the async work.
  return true;
});
