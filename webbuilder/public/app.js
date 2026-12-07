// Bongo APK Builder — home (3 modes + history) → step-by-step wizard

const $ = (id) => document.getElementById(id);

let pollTimer = null;
let buildId = null;
let mode = null;          // website | source | code (set from home cards)
let stepIndex = 0;        // current wizard step
let myEmail = null;
let buildsTimer = null;
let pendingBuild = false; // resume the build right after login

// ================= AUTH MODAL =================

let authMode = "login"; // login | register

function openAuth(note) {
  $("authNote").textContent = note || "";
  $("authNote").classList.toggle("hidden", !note);
  $("authError").textContent = "";
  $("authModal").classList.remove("hidden");
  document.body.style.overflow = "hidden";
  setTimeout(() => $("authEmail").focus(), 60);
}

function closeAuth(userCancelled) {
  $("authModal").classList.add("hidden");
  document.body.style.overflow = "";
  // ইউজার নিজে বন্ধ করলে pending build বাতিল — কিন্তু login সফল হলে থাকবে
  if (userCancelled) pendingBuild = false;
}

$("navLogin").addEventListener("click", () => openAuth());
$("historyLogin").addEventListener("click", () => openAuth());
$("authClose").addEventListener("click", () => closeAuth(true));
$("authModal").addEventListener("click", (e) => {
  if (e.target === $("authModal")) closeAuth(true);
});
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape" && !$("authModal").classList.contains("hidden")) closeAuth(true);
});

$("authModeLogin").addEventListener("click", () => setAuthMode("login"));
$("authModeRegister").addEventListener("click", () => setAuthMode("register"));

function setAuthMode(m) {
  authMode = m;
  $("authModeLogin").classList.toggle("active", m === "login");
  $("authModeRegister").classList.toggle("active", m === "register");
  $("loginBtn").classList.toggle("hidden", m !== "login");
  $("registerBtn").classList.toggle("hidden", m !== "register");
  $("authError").textContent = "";
}

$("loginBtn").addEventListener("click", () => authCall("/api/auth/login"));
$("registerBtn").addEventListener("click", () => authCall("/api/auth/register"));
$("authPassword").addEventListener("keydown", (e) => {
  if (e.key === "Enter") authCall(authMode === "login" ? "/api/auth/login" : "/api/auth/register");
});

$("logoutBtn").addEventListener("click", async () => {
  await fetch("/api/auth/logout", { method: "POST" });
  setLoggedOut();
  showView("home");
});

async function authCall(endpoint) {
  $("authError").textContent = "";
  try {
    const res = await fetch(endpoint, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        email: $("authEmail").value.trim(),
        password: $("authPassword").value
      })
    });
    const data = await res.json();
    if (!res.ok || data.error) throw new Error(data.error || "Something went wrong");
    const created = endpoint.endsWith("/register");
    setLoggedIn(data.email);
    if (created) showToast("Account saved — log in any day with " + data.email + " and your password.");
  } catch (err) {
    $("authError").textContent = err.message;
  }
}

function setLoggedIn(email) {
  myEmail = email;
  $("authEmail").value = "";
  $("authPassword").value = "";
  closeAuth();
  $("avatar").textContent = email.charAt(0).toUpperCase();
  $("navEmail").textContent = email;
  $("navUser").classList.remove("hidden");
  $("navLogin").classList.add("hidden");
  $("historyInvite").classList.add("hidden");
  $("historyIn").classList.remove("hidden");
  loadMyBuilds();
  if (mode === "github") ghInit();
  if (buildsTimer) clearInterval(buildsTimer);
  buildsTimer = setInterval(loadMyBuilds, 15000);
  // resume the build the user tried to start before logging in
  if (pendingBuild) {
    pendingBuild = false;
    setTimeout(() => {
      $("buildBtn").scrollIntoView({ behavior: "smooth", block: "center" });
      setTimeout(() => $("buildBtn").click(), 450);
    }, 150);
  }
}

function setLoggedOut() {
  myEmail = null;
  $("navUser").classList.add("hidden");
  $("navLogin").classList.remove("hidden");
  $("historyInvite").classList.remove("hidden");
  $("historyIn").classList.add("hidden");
  if (buildsTimer) clearInterval(buildsTimer);
}

async function checkSession() {
  try {
    const res = await fetch("/api/auth/me");
    if (res.ok) {
      const data = await res.json();
      setLoggedIn(data.email);
    }
  } catch (ignore) { }
}
checkSession();

// ================= VIEWS =================

function showView(v) {
  $("viewHome").classList.toggle("hidden", v !== "home");
  $("viewWizard").classList.toggle("hidden", v !== "wizard");
  window.scrollTo({ top: 0, behavior: "smooth" });
  if (v === "home" && myEmail) loadMyBuilds();
}

$("navHome").addEventListener("click", () => { if (pollTimer) { /* build running: still allow going home */ } showView("home"); });
$("wizHome").addEventListener("click", () => showView("home"));

// ================= WIZARD (step by step) =================

const STEP_DEFS = {
  source:  "Source",
  basics:  "App info",
  options: "Options",
  ads:     "Ads",
  push:    "Push",
  icon:    "Icon & Splash",
  signing: "Signing",
  review:  "Build"
};

// which steps apply to which mode
const MODE_STEPS = {
  website: ["source", "basics", "options", "ads", "push", "icon", "signing", "review"],
  code:    ["source", "basics", "options", "ads", "push", "icon", "signing", "review"],
  github:  ["source", "basics", "options", "ads", "push", "icon", "signing", "review"],
  // ZIP project: নিজের code/manifest থাকে — WebView options প্রযোজ্য নয়,
  // কিন্তু ads (auto-inject) আর push (google-services.json) কাজ করে
  source:  ["source", "basics", "ads", "push", "icon", "signing", "review"]
};

const MODE_TITLE = {
  website: "Website link → APK",
  source:  "Project ZIP → APK",
  code:    "Paste code → APK",
  github:  "GitHub Repo → APK / AAB"
};

function startWizard(m) {
  mode = m;
  stepIndex = 0;
  $("wizModeTitle").textContent = MODE_TITLE[m];
  // show only the source input for this mode
  $("webSource").classList.toggle("hidden", m !== "website");
  $("srcSource").classList.toggle("hidden", m !== "source");
  $("codeSource").classList.toggle("hidden", m !== "code");
  $("ghSource").classList.toggle("hidden", m !== "github");
  $("sourceTitle").textContent =
    m === "website" ? "Source — your website link"
    : m === "source" ? "Source — your project ZIP"
    : m === "code" ? "Source — paste your code"
    : "Source — your GitHub repository";
  if (m === "github") ghInit();
  // reset status
  $("status").classList.add("hidden");
  $("downloadBtn").classList.add("hidden");
  $("downloadAabBtn").classList.add("hidden");
  $("buildBtn").disabled = false;
  showView("wizard");
  renderRail();
  showStep(0);
}

$("pickWebsite").addEventListener("click", () => startWizard("website"));
$("pickZip").addEventListener("click", () => startWizard("source"));
$("pickCode").addEventListener("click", () => startWizard("code"));
$("pickGithub").addEventListener("click", () => startWizard("github"));

function renderRail() {
  const steps = MODE_STEPS[mode];
  $("wizRail").innerHTML = steps.map((s, i) => `
    <button type="button" class="rail-step" data-i="${i}">
      <span class="rail-dot">${i + 1}</span>
      <span class="rail-label">${STEP_DEFS[s]}</span>
    </button>`).join("");
  document.querySelectorAll(".rail-step").forEach(btn => {
    btn.addEventListener("click", () => {
      const target = parseInt(btn.dataset.i, 10);
      // allow going back freely; forward only through validated steps
      if (target < stepIndex || validateUpTo(target - 1)) showStep(target);
    });
  });
}

function updateRail() {
  const steps = MODE_STEPS[mode];
  document.querySelectorAll(".rail-step").forEach((btn, i) => {
    btn.classList.toggle("done", i < stepIndex);
    btn.classList.toggle("active", i === stepIndex);
  });
}

function showStep(i) {
  stepIndex = i;
  const steps = MODE_STEPS[mode];
  document.querySelectorAll(".step-pane").forEach(pane => {
    pane.classList.toggle("hidden", pane.dataset.step !== steps[i]);
  });
  updateRail();
  $("wizBack").classList.toggle("hidden", i === 0);
  const last = i === steps.length - 1;
  $("wizNext").classList.toggle("hidden", last);
  $("wizNext").textContent = steps[i + 1] === "review" ? "Review →" : "Next →";
  if (steps[i] === "review") renderReview();
  window.scrollTo({ top: 0, behavior: "smooth" });
}

$("wizBack").addEventListener("click", () => { if (stepIndex > 0) showStep(stepIndex - 1); });
$("wizNext").addEventListener("click", () => {
  if (validateStep(MODE_STEPS[mode][stepIndex])) showStep(stepIndex + 1);
});

// validate every step up to index n (inclusive)
function validateUpTo(n) {
  const steps = MODE_STEPS[mode];
  for (let i = 0; i <= n && i < steps.length; i++) {
    if (!validateStep(steps[i])) return false;
  }
  return true;
}

function validateStep(step) {
  switch (step) {
    case "source":
      if (mode === "website" && !$("websiteUrl").value.trim()) { alert("Please enter the website URL"); return false; }
      if (mode === "source" && !sourceZipB64) { alert("Please upload your code ZIP file"); return false; }
      if (mode === "code" && !$("codeText").value.trim()) { alert("Please paste your code"); return false; }
      if (mode === "github") {
        if (!$("ghRepo").value) { alert("Please select a GitHub repository"); return false; }
        if (!$("ghBranch").value) { alert("Please select a branch"); return false; }
        if (ghType !== "web" && ghType !== "android") {
          alert("Detect the project type first — only Web (index.html) and Android (Gradle) projects are supported");
          return false;
        }
      }
      return true;
    case "basics": {
      const name = $("appName").value.trim();
      const pkg = $("packageName").value.trim();
      const ver = $("versionName").value.trim();
      if (!name) { alert("Please enter the app name"); return false; }
      if (!ver) { alert("Please enter the app version — e.g. 1.0"); return false; }
      if (!/^\d+(\.\d+){0,3}$/.test(ver)) {
        alert("Version can only contain numbers and dots — e.g. 1.0 or 2.3.1");
        return false;
      }
      if (!pkg) { alert("Please enter the package name"); return false; }
      if (!/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/.test(pkg)) {
        alert("Invalid package name — e.g. com.example.myapp");
        return false;
      }
      return true;
    }
    case "options": {
      const sb = $("statusBarColor").value.trim();
      const bg = $("bgColor").value.trim();
      if (!/^#[0-9a-fA-F]{6}$/.test(sb)) { alert("Invalid status bar color — e.g. #0F172A"); return false; }
      if (!/^#[0-9a-fA-F]{6}$/.test(bg)) { alert("Invalid background color — e.g. #FFFFFF"); return false; }
      const tz = $("textZoom").value.trim();
      if (tz && (parseInt(tz, 10) < 50 || parseInt(tz, 10) > 200)) {
        alert("Font scale must be 50–200%");
        return false;
      }
      return true;
    }
    case "ads":
      if ($("adsInter").checked) {
        const iv = $("interInterval").value.trim();
        if (iv && (parseInt(iv, 10) < 0 || parseInt(iv, 10) > 120 || isNaN(parseInt(iv, 10)))) {
          alert("Interstitial interval must be 0–120 minutes");
          return false;
        }
      }
      return true;
    case "push":
      if ($("pushEnabled").checked && !gservicesText) {
        alert("Upload google-services.json to enable push notifications");
        return false;
      }
      return true;
    case "icon": {
      if (!appIconB64) {
        alert("Please upload an app icon — it is required");
        return false;
      }
      const secs = parseInt($("splashSeconds").value, 10);
      if (!isNaN(secs) && secs > 0 && !/^#[0-9a-fA-F]{6}$/.test($("splashColor").value.trim() || "#FFFFFF")) {
        alert("Invalid background color — e.g. #FFFFFF");
        return false;
      }
      return true;
    }
    case "signing": {
      if (!$("signingEnabled").checked) return true;
      if (!$("keystorePassword").value || !$("keyAlias").value.trim()) {
        alert("Enter the keystore password and key alias");
        return false;
      }
      if ($("keystorePassword").value.length < 6) {
        alert("Keystore password must be at least 6 characters");
        return false;
      }
      if (/[\s"'$`\\;|&<>]/.test($("keystorePassword").value)
          || /[\s"'$`\\;|&<>]/.test($("keyPassword").value)) {
        alert("Password cannot contain spaces or these characters: \" ' $ ` \\ ; | & < >");
        return false;
      }
      if (signMode() === "upload" && !keystoreB64) {
        alert("Please upload your keystore file, or switch to \"Create a new keystore\"");
        return false;
      }
      return true;
    }
    default:
      return true;
  }
}

function renderReview() {
  const p = commonPayload();
  const src =
    mode === "website" ? $("websiteUrl").value.trim()
    : mode === "source" ? "Uploaded ZIP project"
    : mode === "code" ? "Pasted code (" + $("codeText").value.length + " chars)"
    : "GitHub: " + $("ghRepo").value + " @" + $("ghBranch").value
      + ($("ghFolder").value && $("ghFolder").value !== "." ? " / " + $("ghFolder").value : "");
  const extras = [];
  if (p.adsEnabled) extras.push("Banner ads");
  if (p.adsInter) extras.push("Interstitial" + (p.interInterval !== "0" ? " every " + p.interInterval + " min" : ""));
  if (p.pushEnabled) extras.push("Push");
  if (p.iconEnabled) extras.push("Custom icon");
  if (p.splashEnabled) extras.push("Splash " + p.splashSeconds + "s");
  if (p.signingEnabled) extras.push("Release signed (" + (p.signMode === "create" ? "new key" : "own key") + ", +AAB)");
  if (mode !== "source") {
    if (p.fullscreen) extras.push("Full screen");
    if (p.showTitleBar) extras.push("Title bar");
    if (p.pcMode) extras.push("PC mode");
    if (p.permCamera) extras.push("Camera");
    if (p.permMic) extras.push("Microphone");
    if (p.permLocation) extras.push("Location");
    if (p.permStorage) extras.push("Storage");
    if (p.keepAwake) extras.push("Keep awake");
    if (p.clearCacheExit) extras.push("Clear cache");
    if (p.extLinksBrowser) extras.push("External browser");
    if (p.customUA) extras.push("Custom UA");
    if (p.textZoom !== "100") extras.push("Font " + p.textZoom + "%");
  }
  const rows = [
    ["App", p.appName],
    ["Package", p.packageName],
    ["Version", p.versionName],
    ["Source", src],
    ["Extras", extras.length ? extras.join(" · ") : "—"]
  ];
  $("reviewSummary").innerHTML = rows.map(([k, v]) =>
    `<div class="review-row"><span class="r-k">${escHtml(k)}</span><span class="r-v">${escHtml(v)}</span></div>`
  ).join("");
}

// ================= toggles =================

const toggleMap = [
  ["adsEnabled", "adsFields"],
  ["adsInter", "interFields"],
  ["pushEnabled", "pushFields"],
  ["signingEnabled", "signingFields"]
];
toggleMap.forEach(([cb, panel]) => {
  $(cb).addEventListener("change", (e) => {
    $(panel).classList.toggle("hidden", !e.target.checked);
  });
});

// signing mode: upload own keystore or create a new one
function signMode() {
  return document.querySelector('input[name="signMode"]:checked').value;
}
document.querySelectorAll('input[name="signMode"]').forEach(r => {
  r.addEventListener("change", () => {
    $("signUpload").classList.toggle("hidden", signMode() !== "upload");
    $("signCreate").classList.toggle("hidden", signMode() !== "create");
  });
});

// ================= color swatches (suggested + custom) =================

document.querySelectorAll(".swatch-row").forEach(row => {
  const target = $(row.dataset.for);
  if (!target) return;
  const mark = (c) => {
    c = String(c || "").trim().toLowerCase();
    row.querySelectorAll(".swatch").forEach(s =>
      s.classList.toggle("sel", s.dataset.c.toLowerCase() === c));
  };
  row.querySelectorAll(".swatch").forEach(s => s.addEventListener("click", () => {
    target.value = s.dataset.c;
    mark(s.dataset.c);
  }));
  const custom = row.querySelector(".swatch-custom");
  if (custom) custom.addEventListener("input", () => {
    target.value = custom.value.toUpperCase();
    mark(custom.value);
  });
  target.addEventListener("input", () => mark(target.value.trim()));
  mark(target.value.trim());
});

// ================= file inputs =================

function fileReader(inputId, boxId, onLoaded, maxBytes, tooBigMsg) {
  const input = $(inputId);
  const box = $(boxId);
  input.addEventListener("change", (e) => {
    const f = e.target.files[0];
    if (!f) { box.classList.remove("filled"); onLoaded(""); return; }
    if (maxBytes && f.size > maxBytes) { alert(tooBigMsg); e.target.value = ""; box.classList.remove("filled"); onLoaded(""); return; }
    const reader = new FileReader();
    reader.onload = () => {
      box.classList.add("filled");
      onLoaded(reader.result);
    };
    reader.readAsText(f);
  });
}

function dataUrlReader(inputId, boxId, onLoaded, maxBytes, tooBigMsg, statusId) {
  const input = $(inputId);
  const box = $(boxId);
  const status = statusId ? $(statusId) : null;
  const note = (text) => { if (status) status.textContent = text; };
  input.addEventListener("change", (e) => {
    const f = e.target.files[0];
    if (!f) { box.classList.remove("filled"); note(""); onLoaded(""); return; }
    if (maxBytes && f.size > maxBytes) { alert(tooBigMsg); e.target.value = ""; box.classList.remove("filled"); note(""); onLoaded(""); return; }
    const size = f.size >= 1048576 ? (f.size / 1048576).toFixed(1) + " MB" : Math.ceil(f.size / 1024) + " KB";
    note("Reading 0% …");
    const reader = new FileReader();
    reader.onprogress = (ev) => {
      if (ev.lengthComputable) note("Reading " + Math.round(ev.loaded / ev.total * 100) + "% …");
    };
    reader.onload = () => {
      box.classList.add("filled");
      note("Upload complete ✓ " + size);
      onLoaded(String(reader.result).split(",")[1]);
    };
    reader.onerror = () => { note("Could not read this file"); onLoaded(""); };
    reader.readAsDataURL(f);
  });
}

let gservicesText = "";
fileReader("gservices", "gservicesBox", (v) => { gservicesText = v; });

let sourceZipB64 = "";
dataUrlReader("sourceZip", "sourceZipBox", (v) => { sourceZipB64 = v; }, 40 * 1024 * 1024, "ZIP file too large (max 40 MB)", "sourceZipStatus");

let appIconB64 = "";
dataUrlReader("appIcon", "appIconBox", (v) => { appIconB64 = v; }, 2 * 1024 * 1024, "Icon image too large (max 2 MB)");

let splashImgB64 = "";
dataUrlReader("splashImg", "splashImgBox", (v) => { splashImgB64 = v; }, 3 * 1024 * 1024, "Splash image too large (max 3 MB)");

let keystoreB64 = "";
dataUrlReader("keystoreFile", "keystoreBox", (v) => { keystoreB64 = v; }, 1024 * 1024, "Keystore file too large (max 1 MB)");

// ================= payload =================

function commonPayload() {
  return {
    appName: $("appName").value.trim(),
    packageName: $("packageName").value.trim(),
    versionName: $("versionName").value.trim(),
    adsEnabled: $("adsEnabled").checked,
    admobAppId: $("admobAppId").value.trim(),
    admobBannerId: $("admobBannerId").value.trim(),
    adsInter: $("adsInter").checked,
    admobInterId: $("admobInterId").value.trim(),
    interInterval: $("interInterval").value.trim() || "0",
    pushEnabled: $("pushEnabled").checked,
    googleServicesJson: gservicesText,
    iconEnabled: true,                       // icon এখন আবশ্যক — সবসময় পাঠানো হয়
    appIcon: appIconB64,
    splashEnabled: (parseInt($("splashSeconds").value, 10) || 0) > 0,
    splashImg: splashImgB64,
    splashColor: $("splashColor").value.trim(),
    splashSeconds: $("splashSeconds").value.trim() || "2",
    signingEnabled: $("signingEnabled").checked,
    signMode: signMode(),
    keystore: keystoreB64,
    keystorePassword: $("keystorePassword").value,
    keyAlias: $("keyAlias").value.trim(),
    keyPassword: $("keyPassword").value,
    // app options (website + code modes)
    orientation: $("orientation").value,
    statusBarColor: $("statusBarColor").value,
    bgColor: $("bgColor").value,
    fullscreen: $("fullscreen").checked,
    showTitleBar: $("showTitleBar").checked,
    allowZoom: $("allowZoom").checked,
    allowLongPress: $("allowLongPress").checked,
    showLoading: $("showLoading").checked,
    mediaAutoplay: $("mediaAutoplay").checked,
    pcMode: $("pcMode").checked,
    pullRefresh: $("pullRefresh").checked,
    permCamera: $("permCamera").checked,
    permMic: $("permMic").checked,
    permLocation: $("permLocation").checked,
    permStorage: $("permStorage").checked,
    keepAwake: $("keepAwake").checked,
    clearCacheExit: $("clearCacheExit").checked,
    jsDialogs: $("jsDialogs").checked,
    extLinksBrowser: $("extLinksBrowser").checked,
    customUA: $("customUA").value.trim(),
    textZoom: $("textZoom").value.trim() || "100"
  };
}

// ================= Build =================

$("buildBtn").addEventListener("click", async () => {
  if (!myEmail) {
    pendingBuild = true;
    openAuth("Create a free account to build — your app info is kept and the build starts right after.");
    return;
  }
  // validate the whole wizard again
  const steps = MODE_STEPS[mode];
  for (let i = 0; i < steps.length - 1; i++) {
    if (!validateStep(steps[i])) { showStep(i); return; }
  }

  const payload = commonPayload();
  let endpoint;
  if (mode === "website") {
    payload.websiteUrl = $("websiteUrl").value.trim();
    endpoint = "/api/build/website";
  } else if (mode === "source") {
    payload.sourceZip = sourceZipB64;
    endpoint = "/api/build/source";
  } else if (mode === "github") {
    payload.repo = $("ghRepo").value;
    payload.branch = $("ghBranch").value;
    payload.path = $("ghFolder").value || ".";
    endpoint = "/api/build/github";
  } else {
    const code = $("codeText").value;
    if (code.length > 1024 * 1024) { alert("Code too large (max 1 MB)"); return; }
    payload.codeContent = code;
    endpoint = "/api/build/code";
  }

  $("buildBtn").disabled = true;
  $("status").classList.remove("hidden");
  $("status").scrollIntoView({ behavior: "smooth", block: "nearest" });
  $("downloadBtn").classList.add("hidden");
  $("downloadAabBtn").classList.add("hidden");
  setSteps("queue");
  setStatus("spin", "Uploading project to GitHub…", false);

  try {
    const res = await fetch(endpoint, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload)
    });
    const data = await res.json();
    if (!res.ok || data.error) throw new Error(data.error || "Server error");
    buildId = data.id;
    setSteps("run");
    pollStatus(data);
  } catch (err) {
    if (/log in/i.test(err.message)) {
      // session হারিয়ে গেলে আবার login মডাল — build পরে আবার চালু হবে
      $("status").classList.add("hidden");
      pendingBuild = true;
      openAuth("Your session expired — log in again and the build will start automatically.");
    } else {
      setStatus("fail", err.message, true);
    }
    $("buildBtn").disabled = false;
    loadMyBuilds();
  }
});

// ================= status icons (animated SVG) =================

const ICONS = {
  spin: `<svg viewBox="0 0 40 40" aria-hidden="true">
    <circle cx="20" cy="20" r="15" fill="none" stroke="#e6e8f4" stroke-width="5"/>
    <g class="svg-spin"><path d="M20 5 a15 15 0 0 1 15 15" fill="none" stroke="#2563EB" stroke-width="5" stroke-linecap="round"/></g>
  </svg>`,
  box: `<svg viewBox="0 0 40 40" aria-hidden="true">
    <g class="svg-bounce"><rect x="7" y="13" width="26" height="20" rx="4" fill="#2563EB" opacity=".9"/>
    <path d="M7 17a4 4 0 0 1 4-4h18a4 4 0 0 1 4 4v1H7z" fill="#2563EB"/>
    <path d="M16 9h8v4h-8z" fill="#2563EB"/></g>
  </svg>`,
  ok: `<svg viewBox="0 0 40 40" aria-hidden="true">
    <circle class="svg-pop" cx="20" cy="20" r="16" fill="#e9f9ef" stroke="#22c55e" stroke-width="3"/>
    <path class="svg-pop" d="M13 20.5l5 5 9-10" fill="none" stroke="#22c55e" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"/>
  </svg>`,
  fail: `<svg viewBox="0 0 40 40" aria-hidden="true">
    <circle class="svg-pop" cx="20" cy="20" r="16" fill="#fdecec" stroke="#ef4444" stroke-width="3"/>
    <path class="svg-pop" d="M14.5 14.5l11 11M25.5 14.5l-11 11" stroke="#ef4444" stroke-width="3.5" stroke-linecap="round"/>
  </svg>`
};

// ================= status polling =================

function pollStatus(initial) {
  if (pollTimer) clearInterval(pollTimer);
  let signing = initial && initial.signing;
  let errCount = 0; // transient network hiccup — ৩ বারের আগে ব্যর্থ ধরব না
  pollTimer = setInterval(async () => {
    try {
      const res = await fetch(`/api/build/${buildId}/status`);
      const s = await res.json();
      if (s.error) {
        if (/log in/i.test(s.error)) {
          clearInterval(pollTimer);
          pendingBuild = true;
          $("status").classList.add("hidden");
          openAuth("Session expired — log in again and we'll keep tracking your build.");
          return;
        }
        throw new Error(s.error);
      }
      errCount = 0;
      if (s.signing) signing = true;

      if (s.status === "RUNNING" || s.status === "QUEUED") {
        setSteps("run");
        setStatus("spin", s.message || "Build in progress…", false);
      } else if (s.status === "FINALIZING") {
        setSteps("final");
        setStatus("box", s.message || "Preparing your APK…", false);
      } else if (s.status === "SUCCESS") {
        clearInterval(pollTimer);
        setSteps("done");
        setStatus("ok", s.message || "Your APK is ready!", false);
        $("downloadBtn").href = `/api/build/${buildId}/apk?token=${s.token}`;
        $("downloadBtn").classList.remove("hidden");
        if (signing) {
          $("downloadAabBtn").href = `/api/build/${buildId}/aab?token=${s.token}`;
          $("downloadAabBtn").classList.remove("hidden");
        }
        $("buildBtn").disabled = false;
        loadMyBuilds();
      } else if (s.status === "FAILED") {
        clearInterval(pollTimer);
        setStatus("fail", s.message || "Build failed", true);
        $("buildBtn").disabled = false;
        loadMyBuilds();
      }
    } catch (err) {
      errCount++;
      if (errCount < 4) return; // keep trying
      clearInterval(pollTimer);
      setStatus("fail", err.message, true);
      $("buildBtn").disabled = false;
    }
  }, 4000);
}

function setStatus(type, text, isError) {
  $("statusIcon").innerHTML = ICONS[type] || ICONS.spin;
  const el = $("statusText");
  el.textContent = text;
  el.classList.toggle("error", !!isError);
}

function setSteps(stage) {
  const order = ["queue", "run", "final"];
  const idx = stage === "done" ? 3 : order.indexOf(stage);
  order.forEach((id, i) => {
    const el = $("step-" + id);
    el.classList.toggle("done", i < idx);
    el.classList.toggle("active", i === idx && stage !== "done");
  });
}

// ================= PROJECT HISTORY =================

$("refreshBuilds").addEventListener("click", loadMyBuilds);

const MODE_LABEL = { website: "Website", source: "Code ZIP", code: "Paste code", github: "GitHub Repo" };

async function loadMyBuilds() {
  if (!myEmail) return;
  try {
    const [statsRes, buildsRes] = await Promise.all([
      fetch("/api/my/stats"),
      fetch("/api/my/builds")
    ]);
    const stats = await statsRes.json();
    const builds = await buildsRes.json();

    $("myStats").innerHTML =
      chip("Total: " + (stats.total || 0)) +
      chip("Success: " + (stats.success || 0), "ok") +
      chip("Failed: " + (stats.failed || 0), "bad") +
      chip("Today: " + (stats.today || 0)) +
      (stats.active ? chip("Running: " + stats.active, "run") : "");

    $("buildsList").innerHTML = builds.map(b => {
      const cls = b.status === "SUCCESS" ? "ok" : b.status === "FAILED" ? "bad" : "run";
      const label = b.status === "SUCCESS" ? "Success"
        : b.status === "FAILED" ? (b.message || "Failed")
        : (b.message || "Running");
      let actions = "";
      if (b.status === "SUCCESS") {
        actions = `<a class="mini-btn" href="/api/build/${b.id}/apk?token=${b.token}">⬇️ APK</a>`
          + (b.signing ? ` <a class="mini-btn alt" href="/api/build/${b.id}/aab?token=${b.token}">📦 AAB</a>` : "");
      }
      return `<div class="build-item">
        <div>
          <div class="b-name">${escHtml(b.appName)}</div>
          <div class="b-pkg">${escHtml(b.packageName)}</div>
        </div>
        <div class="b-meta">${escHtml(MODE_LABEL[b.mode] || b.mode)} · ${new Date(b.createdAt).toLocaleString()}</div>
        <span class="chip ${cls}">${escHtml(label)}</span>
        <div class="b-actions">${actions}</div>
      </div>`;
    }).join("") || '<p class="builds-empty">No apps yet — pick a mode above and create your first app 🚀</p>';
  } catch (ignore) { }
}

function chip(text, cls) {
  return `<span class="chip ${cls || ""}">${escHtml(text)}</span>`;
}

function escHtml(s) {
  return String(s || "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

function showToast(text) {
  const el = $("toast");
  if (!el) return;
  el.textContent = text;
  el.classList.remove("hidden");
  clearTimeout(el.__timer);
  el.__timer = setTimeout(() => el.classList.add("hidden"), 6000);
}

// ================= GITHUB REPO MODE =================

let ghType = "";
let ghPendingConnect = false;

function ghNote(text, bad) {
  const el = $("ghStatus");
  el.textContent = text;
  el.classList.toggle("bad", !!bad);
}

async function ghInit() {
  ghType = "";
  $("ghDetectResult").classList.add("hidden");
  $("ghRepoArea").classList.add("hidden");
  ghNote("Checking GitHub connection…", false);
  if (!myEmail) {
    ghNote("Log in to connect GitHub, or use a public repo URL below.", false);
    $("ghConnect").classList.remove("hidden");
    $("ghDisconnect").classList.add("hidden");
    $("ghRefresh").classList.add("hidden");
    return;
  }
  try {
    const r = await fetch("/api/github/status");
    const s = await r.json();
    $("ghConnect").classList.toggle("hidden", s.connected);
    $("ghDisconnect").classList.toggle("hidden", !s.connected);
    ghNote(s.connected ? "Connected as " + (s.login || "GitHub user") : "Not connected — connect to list private repos.", false);
    if (s.connected) {
      $("ghRepoArea").classList.remove("hidden");
      $("ghRefresh").classList.remove("hidden");
      await ghLoadRepos();
    } else if (s.configured === false) {
      ghNote("GitHub OAuth is not configured on the server — add github.client.id / github.client.secret to config.properties. Public repos still work by URL.", true);
    }
    if (ghPendingConnect && s.connected) ghPendingConnect = false;
  } catch (e) {
    ghNote("Could not reach server: " + e.message, true);
  }
}

async function ghApi(url) {
  const r = await fetch(url);
  const d = await r.json();
  if (!r.ok || d.error) throw new Error(d.error || "GitHub request failed");
  return d;
}

function ghFillSelect(sel, items, label) {
  sel.innerHTML = '<option value="">' + escHtml(label) + "</option>" + items.map(i =>
    '<option value="' + escHtml(i.name || i.path || i.fullName) + '">' + escHtml(i.name || i.path || i.fullName) + "</option>").join("");
}

async function ghLoadRepos() {
  try {
    const repos = await ghApi("/api/github/repos");
    window.__ghRepos = repos;
    $("ghRepo").innerHTML = repos.map(r =>
      '<option value="' + escHtml(r.fullName) + '">' + escHtml(r.name) + (r.private ? " 🔒" : "") + "</option>").join("");
    if (repos.length) await ghLoadBranches();
    else ghNote("No repositories found for this GitHub account.", false);
  } catch (e) { ghNote(e.message, true); }
}

$("ghSearch").addEventListener("input", () => {
  const q = $("ghSearch").value.trim().toLowerCase();
  const repos = window.__ghRepos || [];
  $("ghRepo").innerHTML = repos.filter(r => !q || r.fullName.toLowerCase().includes(q))
          .map(r => '<option value="' + escHtml(r.fullName) + '">' + escHtml(r.name) + (r.private ? " 🔒" : "") + "</option>").join("");
});

async function ghLoadBranches() {
  const repo = $("ghRepo").value;
  if (!repo) return;
  ghType = "";
  try {
    const branches = await ghApi("/api/github/branches?repo=" + encodeURIComponent(repo));
    ghFillSelect($("ghBranch"), branches, "Select branch…");
    const def = (window.__ghRepos || []).find(r => r.fullName === repo)?.defaultBranch;
    if (def && branches.some(b => b.name === def)) $("ghBranch").value = def;
    if (branches.length === 1) $("ghBranch").value = branches[0].name;
    await ghLoadFolders();
  } catch (e) { ghNote(e.message, true); }
}

async function ghLoadFolders() {
  const repo = $("ghRepo").value, branch = $("ghBranch").value;
  if (!repo || !branch) return;
  try {
    const folders = await ghApi("/api/github/folders?repo=" + encodeURIComponent(repo) + "&branch=" + encodeURIComponent(branch));
    ghFillSelect($("ghFolder"), folders, "Repository root (.)");
    $("ghFolder").value = ".";
    await ghDetect();
  } catch (e) { ghNote(e.message, true); }
}

async function ghDetect() {
  const repo = $("ghRepo").value, branch = $("ghBranch").value;
  if (!repo || !branch) return;
  const box = $("ghDetectResult");
  box.classList.remove("hidden", "bad");
  box.textContent = "Detecting project type…";
  ghType = "";
  try {
    const r = await ghApi("/api/github/detect?repo=" + encodeURIComponent(repo)
            + "&branch=" + encodeURIComponent(branch)
            + "&path=" + encodeURIComponent($("ghFolder").value || "."));
    ghType = r.type;
    const names = { web: "Web project (index.html)", android: "Android Studio project (Gradle)" };
    box.textContent = "Detected: " + (names[r.type] || r.type) + " · " + r.files + " files"
            + (r.message ? " — " + r.message : "");
    box.classList.toggle("bad", r.type !== "web" && r.type !== "android");
  } catch (e) {
    box.textContent = e.message;
    box.classList.add("bad");
  }
}

$("ghConnect").addEventListener("click", () => {
  if (!myEmail) { ghPendingConnect = true; openAuth("Log in first to connect your GitHub account."); return; }
  window.location.href = "/api/github/connect";
});
$("ghUsePublic").addEventListener("click", async () => {
  let v = $("ghPublicUrl").value.trim();
  if (!v) { alert("Enter a public GitHub repo URL or owner/repo"); return; }
  v = v.replace(/^https?:\/\/github\.com\//i, "").replace(/^git@github\.com:/i, "").replace(/\.git$/i, "").replace(/\/+$/, "");
  if (!/^[\w.\-]+\/[\w.\-]+$/.test(v)) { alert("Use a URL like https://github.com/owner/repo"); return; }
  $("ghRepoArea").classList.remove("hidden");
  $("ghRepo").innerHTML = '<option value="' + escHtml(v) + '">' + escHtml(v) + "</option>";
  $("ghBranch").innerHTML = "";
  $("ghFolder").innerHTML = "";
  ghNote("Using public repo " + v + " (no token needed).", false);
  await ghLoadBranches();
});
$("ghDisconnect").addEventListener("click", async () => {
  await fetch("/api/github/disconnect", { method: "POST" });
  await ghInit();
});
$("ghRefresh").addEventListener("click", ghLoadRepos);
$("ghRepo").addEventListener("change", ghLoadBranches);
$("ghBranch").addEventListener("change", () => { ghLoadFolders(); });
$("ghFolder").addEventListener("change", ghDetect);
$("ghDetect").addEventListener("click", ghDetect);
