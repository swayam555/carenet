"use strict";
/* Carenet console: plain JS, hash routing, talks only to the gateway. */

const state = { token: null, user: null, config: { openSignup: true } };
const $ = (sel, root = document) => root.querySelector(sel);
const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];
const main = () => $("#main");

/* ---------- helpers ---------- */
function esc(v) {
  return String(v ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}
const inr = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", minimumFractionDigits: 2 });
const money = v => inr.format(Number(v || 0));
const count = new Intl.NumberFormat("en-IN");
function fmtDate(d) {
  if (!d) return "–";
  const [y, m, day] = String(d).slice(0, 10).split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, day)).toLocaleDateString("en-IN", { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" });
}
function fmtTime(t) {
  if (!t) return "–";
  return new Date(t).toLocaleString("en-IN", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
}
function ago(t) {
  const s = Math.round((Date.now() - new Date(t).getTime()) / 1000);
  if (s < 60) return "just now";
  if (s < 3600) return Math.floor(s / 60) + " min ago";
  if (s < 86400) return Math.floor(s / 3600) + " h ago";
  return fmtTime(t);
}
function todayIso() {
  const d = new Date();
  return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 10);
}
const badge = (text, cls) => `<span class="badge b-${esc(cls || String(text).toLowerCase())}">${esc(String(text).replace(/_/g, " "))}</span>`;
const canWrite = () => state.user && (state.user.role === "ADMIN" || state.user.role === "STAFF");
const isAdmin = () => state.user && state.user.role === "ADMIN";

let toastTimer;
function toast(msg, bad = false) {
  const t = $("#toast");
  t.textContent = msg;
  t.classList.toggle("bad", bad);
  t.classList.remove("hidden");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.add("hidden"), 3500);
}

/* ---------- API ---------- */
class ApiError extends Error {
  constructor(status, body) {
    super((body && body.message) || "Request failed (" + status + ")");
    this.status = status;
    this.body = body || {};
  }
}

async function api(path, { method = "GET", body, auth = true } = {}) {
  const headers = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (auth && state.token) headers.Authorization = "Bearer " + state.token;
  let res;
  try {
    res = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    throw new ApiError(0, { message: "Can't reach Carenet. Check your connection." });
  }
  const text = await res.text();
  let data = null;
  if (text) {
    try { data = JSON.parse(text); } catch { data = { message: text.slice(0, 200) }; }
  }
  if (res.status === 401 && auth && state.token) {
    logout("Your session has ended. Please sign in again.");
    const e = new ApiError(401, data);
    e.sessionEnded = true;
    throw e;
  }
  if (!res.ok) throw new ApiError(res.status, data);
  return data;
}

/* ---------- forms ---------- */
function clearErrors(form) {
  $$(".err", form).forEach(e => (e.textContent = ""));
  $$(".invalid", form).forEach(e => e.classList.remove("invalid"));
  const a = $(".alert", form);
  if (a) { a.textContent = ""; a.classList.add("hidden"); }
}

function showErrors(form, err) {
  const fields = (err.body && err.body.fields) || {};
  let placed = false;
  for (const [name, msg] of Object.entries(fields)) {
    const slot = $(`.err[data-for="${CSS.escape(name)}"]`, form);
    const input = form.elements[name];
    if (slot) { slot.textContent = msg; placed = true; }
    if (input && input.classList) input.classList.add("invalid");
  }
  const first = $(".invalid", form);
  if (first) first.focus();
  const a = $(".alert", form);
  if (a && (!placed || err.status !== 400)) {
    a.textContent = err.message;
    a.classList.remove("hidden");
  } else if (!a && !placed) toast(err.message, true);
}

function formData(form) {
  const out = {};
  for (const el of form.elements) {
    if (!el.name || el.disabled) continue;
    out[el.name] = el.type === "checkbox" ? el.checked : el.value;
  }
  return out;
}

async function submitting(form, fn) {
  const btn = $("button[type=submit]", form);
  clearErrors(form);
  if (btn) btn.disabled = true;
  try {
    return await fn();
  } catch (e) {
    if (!e.sessionEnded) showErrors(form, e);
    return undefined;
  } finally {
    if (btn) btn.disabled = false;
  }
}

/* ---------- modal ---------- */
let lastFocus = null;
function openModal(html, { narrow = false } = {}) {
  lastFocus = document.activeElement;
  const root = $("#modal-root");
  root.innerHTML = `<div class="backdrop"><div class="modal ${narrow ? "narrow" : ""}" role="dialog" aria-modal="true">${html}</div></div>`;
  const modal = $(".modal", root);
  const title = $("h2", modal);
  if (title) { title.id = "modal-title"; modal.setAttribute("aria-labelledby", "modal-title"); }
  $(".backdrop", root).addEventListener("mousedown", e => { if (e.target.classList.contains("backdrop")) closeModal(); });
  $$("[data-close]", modal).forEach(b => b.addEventListener("click", closeModal));
  const focusable = $("input, select, textarea, button", modal);
  if (focusable) focusable.focus();
  return modal;
}
function closeModal() {
  $("#modal-root").innerHTML = "";
  if (lastFocus && lastFocus.focus) lastFocus.focus();
}
document.addEventListener("keydown", e => {
  if (e.key === "Escape" && $("#modal-root").innerHTML) closeModal();
  if (e.key === "Tab" && $("#modal-root .modal")) {
    const items = $$("#modal-root .modal input, #modal-root .modal select, #modal-root .modal textarea, #modal-root .modal button, #modal-root .modal a[href]").filter(x => !x.disabled);
    if (!items.length) return;
    const first = items[0], last = items[items.length - 1];
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  }
});

function confirmBox(title, message, okLabel, danger = true) {
  return new Promise(resolve => {
    const m = openModal(`<h2>${esc(title)}</h2><p>${esc(message)}</p>
      <div class="actions end"><button class="btn" data-no>Cancel</button><button class="btn ${danger ? "danger solid" : "primary"}" data-yes>${esc(okLabel)}</button></div>`, { narrow: true });
    $("[data-no]", m).addEventListener("click", () => { closeModal(); resolve(false); });
    $("[data-yes]", m).addEventListener("click", () => { closeModal(); resolve(true); });
    $("[data-no]", m).focus();
  });
}

/* ---------- auth ---------- */
let registering = false;

function saveSession(r) {
  state.token = r.token;
  state.user = r.user;
  sessionStorage.setItem("carenet.token", r.token);
  sessionStorage.setItem("carenet.user", JSON.stringify(r.user));
}

function logout(message) {
  state.token = null;
  state.user = null;
  sessionStorage.removeItem("carenet.token");
  sessionStorage.removeItem("carenet.user");
  closeModal();
  showLogin();
  if (message) {
    const a = $("#login-error");
    a.textContent = message;
    a.classList.remove("hidden");
  }
}

function setLoginMode(reg) {
  registering = reg;
  $("#login-title").textContent = reg ? "Create an account" : "Sign in";
  $("#login-sub").textContent = reg ? "New accounts can view records. An administrator can give you more access." : "Clinic console for patients, billing and reports.";
  $("#reg-name-field").classList.toggle("hidden", !reg);
  $("#login-submit").textContent = reg ? "Create account" : "Sign in";
  $("#login-password").autocomplete = reg ? "new-password" : "current-password";
  const sw = $("#signup-switch");
  if (!state.config.openSignup) { sw.innerHTML = ""; return; }
  sw.innerHTML = reg ? `Already have an account? <button type="button" class="link" id="to-login">Sign in</button>`
    : `New here? <button type="button" class="link" id="to-register">Create an account</button>`;
  const b = $("#to-login, #to-register", sw);
  b.addEventListener("click", () => { clearErrors($("#login-form")); setLoginMode(!reg); });
}

function showLogin() {
  $("#app").classList.add("hidden");
  $("#login-view").classList.remove("hidden");
  setLoginMode(false);
  $("#login-password").value = "";
  $("#login-email").focus();
}

$("#login-form").addEventListener("submit", async e => {
  e.preventDefault();
  const form = e.currentTarget;
  const d = formData(form);
  if (!registering) delete d.name;
  const r = await submitting(form, () => api(registering ? "/auth/register" : "/auth/login", { method: "POST", body: d, auth: false }));
  if (!r) return;
  saveSession(r);
  form.reset();
  enterApp();
});

/* ---------- shell ---------- */
function shortName(name) {
  const parts = String(name || "").trim().split(/\s+/);
  // "Dr. Neha Kapoor" → "Dr. Neha", "Ravi Kumar" → "Ravi"
  return /^(dr|mr|mrs|ms|mx|prof)\.?$/i.test(parts[0]) && parts.length > 1 ? parts[0] + " " + parts[1] : parts[0] || "Account";
}

function enterApp() {
  $("#login-view").classList.add("hidden");
  $("#app").classList.remove("hidden");
  $("#who").textContent = shortName(state.user.name) + " · " + state.user.role.toLowerCase();
  $$(".admin-only").forEach(x => x.classList.toggle("hidden", !isAdmin()));
  if (!location.hash || location.hash === "#") location.hash = "#/patients";
  else route();
}

$("#menu-btn").addEventListener("click", () => {
  const open = $("#nav").classList.toggle("open");
  $("#menu-btn").setAttribute("aria-expanded", String(open));
});

const routes = [
  [/^#\/patients\/?$/, () => patientsPage()],
  [/^#\/patients\/([0-9a-f-]{36})$/, m => patientPage(m[1])],
  [/^#\/dashboard$/, () => dashboardPage()],
  [/^#\/notifications$/, () => notificationsPage()],
  [/^#\/system$/, () => systemPage()],
  [/^#\/users$/, () => usersPage()],
  [/^#\/account$/, () => accountPage()],
];

function route() {
  if (!state.token) return;
  closeModal();
  $("#nav").classList.remove("open");
  const hash = location.hash.split("?")[0];
  const section = (hash.match(/^#\/(\w+)/) || [])[1];
  $$(".nav a").forEach(a => a.classList.toggle("on", a.dataset.nav === section));
  for (const [re, fn] of routes) {
    const m = hash.match(re);
    if (m) {
      Promise.resolve(fn(m)).catch(err => {
        if (err.sessionEnded) return;
        main().innerHTML = `<div class="card"><h1>Something went wrong</h1><p class="muted">${esc(err.message)}</p><button class="btn" id="retry">Try again</button></div>`;
        $("#retry").addEventListener("click", route);
      });
      main().focus({ preventScroll: true });
      return;
    }
  }
  main().innerHTML = `<div class="card"><h1>Page not found</h1><p><a href="#/patients">Back to patients</a></p></div>`;
}
window.addEventListener("hashchange", route);

function params() {
  return new URLSearchParams(location.hash.split("?")[1] || "");
}
function setParams(p) {
  const base = location.hash.split("?")[0];
  const s = p.toString();
  history.replaceState(null, "", base + (s ? "?" + s : ""));
}

/* ---------- patients ---------- */
const GENDERS = { "": "Not given", FEMALE: "Female", MALE: "Male", OTHER: "Other", UNDISCLOSED: "Prefer not to say" };

async function patientsPage() {
  const p = params();
  const q = p.get("q") || "", page = Number(p.get("page") || 0), sort = p.get("sort") || "createdAt", dir = p.get("dir") || "desc";
  main().innerHTML = `
    <div class="page-head"><div><h1>Patients</h1><p class="muted" id="pcount">Loading…</p></div>
      ${canWrite() ? `<button class="btn primary" id="new-patient">+ New patient</button>` : ""}</div>
    <div class="card">
      <form class="toolbar" id="search-form" role="search">
        <label class="sr" for="q">Search patients</label>
        <input type="search" id="q" name="q" placeholder="Name, email, phone or CN-number" value="${esc(q)}">
        <button class="btn" type="submit">Search</button>
        ${q ? `<button class="btn ghost" type="button" id="clear-q">Clear</button>` : ""}
      </form>
      <div class="table-wrap"><table>
        <thead><tr>
          <th><button class="sort" data-sort="name">Name${arrow("name", sort, dir)}</button></th>
          <th class="hide-sm">Contact</th>
          <th class="hide-sm"><button class="sort" data-sort="dateOfBirth">Age${arrow("dateOfBirth", sort, dir)}</button></th>
          <th><button class="sort" data-sort="registeredDate">Registered${arrow("registeredDate", sort, dir)}</button></th>
          <th>Billing</th>
        </tr></thead>
        <tbody id="prows"><tr><td colspan="5" class="empty">Loading…</td></tr></tbody>
      </table></div>
      <div class="pager" id="pager"></div>
    </div>`;
  $("#search-form").addEventListener("submit", e => {
    e.preventDefault();
    const np = new URLSearchParams({ q: $("#q").value.trim(), sort, dir });
    if (!np.get("q")) np.delete("q");
    location.hash = "#/patients?" + np;
  });
  const clear = $("#clear-q");
  if (clear) clear.addEventListener("click", () => (location.hash = "#/patients"));
  $$("button.sort").forEach(b => b.addEventListener("click", () => {
    const s = b.dataset.sort;
    const np = params();
    np.set("dir", s === sort && dir === "asc" ? "desc" : "asc");
    np.set("sort", s);
    np.delete("page");
    location.hash = "#/patients?" + np;
  }));
  const nb = $("#new-patient");
  if (nb) nb.addEventListener("click", () => patientForm());

  const data = await api(`/api/patients?${new URLSearchParams({ q, page, size: 20, sort, dir })}`);
  $("#pcount").textContent = data.total === 0 ? (q ? "No matches" : "No patients yet")
    : `${count.format(data.total)} patient${data.total === 1 ? "" : "s"}${q ? ` matching “${q}”` : ""}`;
  const rows = $("#prows");
  if (!data.items.length) {
    rows.innerHTML = `<tr><td colspan="5" class="empty">${q ? "No patients match your search." : canWrite() ? "No patients yet. Register the first one with “New patient”." : "No patients yet."}</td></tr>`;
  } else {
    rows.innerHTML = data.items.map(x => `
      <tr class="click" data-id="${esc(x.id)}" tabindex="0">
        <td><strong>${esc(x.name)}</strong><div class="muted small">${esc(GENDERS[x.gender || ""])}</div></td>
        <td class="hide-sm">${esc(x.email)}<div class="muted small">${esc(x.phone || "")}</div></td>
        <td class="hide-sm">${x.age ?? "–"}</td>
        <td>${fmtDate(x.registeredDate)}</td>
        <td>${badge(x.billing.status)}<div class="muted small">${esc(x.billing.accountNumber || "")}</div></td>
      </tr>`).join("");
    $$("tr.click", rows).forEach(tr => {
      const go = () => (location.hash = "#/patients/" + tr.dataset.id);
      tr.addEventListener("click", go);
      tr.addEventListener("keydown", e => { if (e.key === "Enter") go(); });
    });
  }
  pager($("#pager"), data, n => {
    const np = params();
    np.set("page", n);
    location.hash = "#/patients?" + np;
  });
}

function arrow(field, sort, dir) {
  return field === sort ? (dir === "asc" ? " ↑" : " ↓") : "";
}

function pager(el, data, go) {
  if (data.totalPages <= 1) { el.innerHTML = ""; return; }
  el.innerHTML = `<span class="muted small">Page ${data.page + 1} of ${data.totalPages}</span>
    <span class="actions"><button class="btn sm" data-p="${data.page - 1}" ${data.page === 0 ? "disabled" : ""}>← Previous</button>
    <button class="btn sm" data-p="${data.page + 1}" ${data.page + 1 >= data.totalPages ? "disabled" : ""}>Next →</button></span>`;
  $$("button", el).forEach(b => b.addEventListener("click", () => go(Number(b.dataset.p))));
}

function patientForm(p) {
  const editing = !!p;
  const v = p || { registeredDate: todayIso() };
  const m = openModal(`
    <h2>${editing ? "Edit patient" : "New patient"}</h2>
    <form id="pform" novalidate>
      <p class="alert hidden" role="alert"></p>
      <div class="field"><label for="f-name">Full name</label><input id="f-name" name="name" maxlength="100" value="${esc(v.name)}" autocomplete="off"><span class="err" data-for="name"></span></div>
      <div class="row">
        <div class="field"><label for="f-email">Email</label><input id="f-email" name="email" type="email" value="${esc(v.email)}" autocomplete="off"><span class="err" data-for="email"></span></div>
        <div class="field"><label for="f-phone">Phone <span class="muted">(optional)</span></label><input id="f-phone" name="phone" type="tel" value="${esc(v.phone)}" placeholder="+91 98765 43210"><span class="err" data-for="phone"></span></div>
      </div>
      <div class="row">
        <div class="field"><label for="f-dob">Date of birth</label><input id="f-dob" name="dateOfBirth" type="date" max="${todayIso()}" min="1900-01-01" value="${esc(v.dateOfBirth)}"><span class="err" data-for="dateOfBirth"></span></div>
        <div class="field"><label for="f-gender">Gender <span class="muted">(optional)</span></label><select id="f-gender" name="gender">
          ${Object.entries(GENDERS).map(([k, l]) => `<option value="${k}" ${k === (v.gender || "") ? "selected" : ""}>${l}</option>`).join("")}</select><span class="err" data-for="gender"></span></div>
      </div>
      <div class="field"><label for="f-address">Address</label><input id="f-address" name="address" maxlength="255" value="${esc(v.address)}"><span class="err" data-for="address"></span></div>
      <div class="field"><label for="f-reg">Registered on</label><input id="f-reg" name="registeredDate" type="date" max="${todayIso()}" value="${esc(v.registeredDate)}"><span class="err" data-for="registeredDate"></span></div>
      <div class="field"><label for="f-notes">Notes <span class="muted">(optional, e.g. allergies)</span></label><textarea id="f-notes" name="notes" maxlength="1000">${esc(v.notes)}</textarea><span class="err" data-for="notes"></span></div>
      <div class="actions end"><button type="button" class="btn" data-close>Cancel</button><button type="submit" class="btn primary">${editing ? "Save changes" : "Register patient"}</button></div>
    </form>`);
  $("#pform", m).addEventListener("submit", async e => {
    e.preventDefault();
    const form = e.currentTarget;
    const d = formData(form);
    for (const k of ["dateOfBirth", "registeredDate"]) if (!d[k]) d[k] = null;
    if (editing) d.version = p.version;
    const saved = await submitting(form, () => api(editing ? "/api/patients/" + p.id : "/api/patients", { method: editing ? "PUT" : "POST", body: d }));
    if (!saved) return;
    closeModal();
    if (editing) {
      toast("Changes saved");
      route();
    } else {
      toast(saved.billing.status === "ACTIVE" ? `Registered · billing account ${saved.billing.accountNumber}` : "Registered · billing account will open shortly");
      location.hash = "#/patients/" + saved.id;
    }
  });
}

async function patientPage(id) {
  main().innerHTML = `<p class="skeleton">Loading patient…</p>`;
  let p;
  try {
    p = await api("/api/patients/" + id);
  } catch (e) {
    if (e.status === 404) {
      main().innerHTML = `<div class="card"><h1>Patient not found</h1><p class="muted">They may have been removed.</p><a class="btn" href="#/patients">Back to patients</a></div>`;
      return;
    }
    throw e;
  }
  main().innerHTML = `
    <p class="small"><a href="#/patients">← Patients</a></p>
    <div class="page-head"><div><h1>${esc(p.name)}</h1>
      <p class="muted">${p.age ?? "–"} years · ${esc(GENDERS[p.gender || ""])} · registered ${fmtDate(p.registeredDate)}</p></div>
      <div class="actions">
        ${canWrite() ? `<button class="btn" id="edit">Edit</button>` : ""}
        ${isAdmin() ? `<button class="btn danger" id="remove">Remove</button>` : ""}
      </div></div>
    <div class="grid detail-grid">
      <section class="card">
        <h2>Details</h2>
        <dl class="facts">
          <dt>Email</dt><dd>${esc(p.email)}</dd>
          <dt>Phone</dt><dd>${esc(p.phone || "–")}</dd>
          <dt>Date of birth</dt><dd>${fmtDate(p.dateOfBirth)}</dd>
          <dt>Address</dt><dd>${esc(p.address)}</dd>
          <dt>Notes</dt><dd>${esc(p.notes || "–")}</dd>
          <dt>Added</dt><dd>${fmtTime(p.createdAt)} by ${esc(p.createdBy || "–")}</dd>
          <dt>Last change</dt><dd>${fmtTime(p.updatedAt)} by ${esc(p.updatedBy || "–")}</dd>
        </dl>
      </section>
      <section class="card" id="billing"><h2>Billing</h2><p class="muted">Loading statement…</p></section>
    </div>`;
  const edit = $("#edit");
  if (edit) edit.addEventListener("click", () => patientForm(p));
  const rm = $("#remove");
  if (rm) rm.addEventListener("click", async () => {
    if (!(await confirmBox("Remove " + p.name + "?", "Their record is deleted and their billing account is closed. The billing history is kept.", "Remove patient"))) return;
    try {
      await api("/api/patients/" + p.id, { method: "DELETE" });
      toast(p.name + " was removed");
      location.hash = "#/patients";
    } catch (e) {
      toast(e.message, true);
    }
  });
  loadBilling(p);
}

async function loadBilling(p) {
  const box = $("#billing");
  if (!box) return;
  let s;
  try {
    s = await api(`/api/patients/${p.id}/billing`);
  } catch (e) {
    if (e.sessionEnded) return;
    const pending = e.body && e.body.error === "billing_pending";
    box.innerHTML = `<h2>Billing</h2><p class="note">${esc(e.message)}</p><button class="btn" id="billing-retry">${pending ? "Check again" : "Try again"}</button>`;
    $("#billing-retry").addEventListener("click", () => loadBilling(p));
    return;
  }
  const owed = Number(s.balance);
  box.innerHTML = `
    <div class="page-head"><h2>Billing <span class="muted small">${esc(s.accountNumber)}</span></h2>${badge(s.status)}</div>
    <div class="grid cols-2">
      <div class="stat"><span class="label">${owed < 0 ? "In credit" : "Balance due"}</span><span class="value ${owed > 0 ? "owed" : owed < 0 ? "credit" : ""}">${money(Math.abs(owed))}</span></div>
      <div class="stat"><span class="label">Charged / paid</span><span class="sub">${money(s.totalCharged)} charged<br>${money(s.totalPaid)} paid</span></div>
    </div>
    ${canWrite() && s.status === "ACTIVE" ? `<div class="toolbar gap-top"><button class="btn" id="add-charge">+ Charge</button><button class="btn primary" id="add-payment">Record payment</button></div>` : ""}
    <h3 class="sr">Statement</h3>
    <div class="table-wrap"><table class="ledger"><thead><tr><th>When</th><th>Item</th><th class="num">Amount</th><th class="num hide-sm">Balance</th></tr></thead>
    <tbody>${s.entries.length ? s.entries.map(e => `<tr>
      <td class="small">${fmtTime(e.createdAt)}</td>
      <td>${esc(e.description)}${e.reference ? `<div class="muted small">Ref ${esc(e.reference)}</div>` : ""}</td>
      <td class="num kind-${e.kind.toLowerCase()}">${e.kind === "PAYMENT" ? "−" : "+"}${money(e.amount)}</td>
      <td class="num hide-sm">${money(e.balanceAfter)}</td></tr>`).join("")
      : `<tr><td colspan="4" class="empty">No charges or payments yet.</td></tr>`}</tbody></table></div>`;
  const c = $("#add-charge");
  if (c) c.addEventListener("click", () => moneyForm(p, "charge", () => loadBilling(p)));
  const pay = $("#add-payment");
  if (pay) pay.addEventListener("click", () => moneyForm(p, "payment", () => loadBilling(p), owed));
}

function moneyForm(p, kind, done, owed) {
  const charge = kind === "charge";
  const key = crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random();
  const m = openModal(`
    <h2>${charge ? "Add a charge" : "Record a payment"}</h2>
    <form id="mform" novalidate>
      <p class="alert hidden" role="alert"></p>
      ${charge ? `<div class="field"><label for="m-desc">What for</label><input id="m-desc" name="description" maxlength="200" placeholder="Consultation, X-ray, medicines…"><span class="err" data-for="description"></span></div>` : ""}
      <div class="field"><label for="m-amount">Amount (₹)</label><input id="m-amount" name="amount" inputmode="decimal" placeholder="0.00" value="${!charge && owed > 0 ? Number(owed).toFixed(2) : ""}"><span class="err" data-for="amount"></span></div>
      ${charge ? "" : `<div class="row">
        <div class="field"><label for="m-method">Method</label><select id="m-method" name="method">
          <option value="UPI">UPI</option><option value="CASH">Cash</option><option value="CARD">Card</option><option value="INSURANCE">Insurance</option><option value="BANK_TRANSFER">Bank transfer</option></select><span class="err" data-for="method"></span></div>
        <div class="field"><label for="m-ref">Reference <span class="muted">(optional)</span></label><input id="m-ref" name="reference" maxlength="100" placeholder="UPI ref, receipt no."><span class="err" data-for="reference"></span></div></div>`}
      <div class="actions end"><button type="button" class="btn" data-close>Cancel</button><button type="submit" class="btn primary">${charge ? "Add charge" : "Record payment"}</button></div>
    </form>`, { narrow: true });
  $("#mform", m).addEventListener("submit", async e => {
    e.preventDefault();
    const form = e.currentTarget;
    const d = formData(form);
    const amount = String(d.amount).replace(/[₹,\s]/g, "");
    if (!/^\d+(\.\d{1,2})?$/.test(amount) || Number(amount) <= 0) {
      clearErrors(form);
      showErrors(form, new ApiError(400, { message: "Please fix the highlighted fields", fields: { amount: "Enter an amount like 500 or 499.50" } }));
      return;
    }
    d.amount = amount;
    d.idempotencyKey = key; // a double-click or retry can't charge twice
    const r = await submitting(form, () => api(`/api/patients/${p.id}/billing/${charge ? "charges" : "payments"}`, { method: "POST", body: d }));
    if (!r) return;
    closeModal();
    toast(charge ? "Charge added" : "Payment recorded");
    done();
  });
}

/* ---------- dashboard ---------- */
async function dashboardPage() {
  const days = Number(params().get("days") || 30);
  main().innerHTML = `<div class="page-head"><div><h1>Dashboard</h1><p class="muted">Built from patient events by the analytics service. No names or emails are kept there.</p></div>
    <label class="actions"><span class="small muted">Period</span><select id="days">${[7, 30, 90, 365].map(d => `<option value="${d}" ${d === days ? "selected" : ""}>Last ${d} days</option>`).join("")}</select></label></div>
    <p class="skeleton">Loading…</p>`;
  $("#days").addEventListener("change", e => (location.hash = "#/dashboard?days=" + e.target.value));
  const s = await api("/api/analytics/summary?days=" + days);
  const t = s.totals;
  const bandMax = Math.max(1, ...Object.values(s.ageBands));
  const genderMax = Math.max(1, ...Object.values(s.gender));
  main().querySelector(".skeleton").outerHTML = `
    <div class="grid cols-4">
      ${stat("Current patients", count.format(t.currentPatients), `${count.format(t.registered)} registered in total`)}
      ${stat("New in period", count.format(s.registeredInPeriod), `${fmtDate(s.from)} – ${fmtDate(s.to)}`)}
      ${stat("Record updates", count.format(t.updated), `${count.format(t.removed)} removed`)}
      ${stat("Events processed", count.format(t.eventsProcessed), t.rejectedMessages ? `${t.rejectedMessages} unreadable skipped` : "none rejected")}
    </div>
    <div class="grid cols-2 gap-top">
      <section class="card chart"><h2>Registrations per day</h2>${barChart(s.daily)}
        <div class="legend"><span><i class="reg"></i>Registered</span><span><i class="rem"></i>Removed</span></div></section>
      <section class="card"><h2>Recent activity</h2>${s.recent.length ? `<ul class="activity">${s.recent.map(r => `<li><span>${badge(r.type.replace("PATIENT_", ""), r.type === "PATIENT_DELETED" ? "closed" : r.type === "PATIENT_CREATED" ? "active" : "viewer")}
        ${r.type === "PATIENT_DELETED" ? `<span class="muted">patient ${esc(r.patientId.slice(0, 8))}</span>` : `<a href="#/patients/${esc(r.patientId)}">patient ${esc(r.patientId.slice(0, 8))}</a>`}</span>
        <span class="muted small">${esc(r.actor || "")} · ${ago(r.occurredAt)}</span></li>`).join("")}</ul>` : `<p class="muted">No activity yet.</p>`}</section>
      <section class="card"><h2>Age groups</h2>${Object.entries(s.ageBands).map(([k, v]) => hbar(k, v, bandMax)).join("")}</section>
      <section class="card"><h2>Gender</h2>${Object.entries(s.gender).map(([k, v]) => hbar(GENDERS[k] || k, v, genderMax)).join("")}
        <h2 class="top-gap">Most registrations</h2>${s.topStaff.length ? `<ul class="activity">${s.topStaff.map(x => `<li><span>${esc(x.actor)}</span><strong>${x.registered}</strong></li>`).join("")}</ul>` : `<p class="muted">Nobody in this period.</p>`}</section>
    </div>`;
  $$(".hbar .fill").forEach(f => (f.style.width = f.dataset.w + "%"));
}

function stat(label, value, sub) {
  return `<div class="card stat"><span class="label">${esc(label)}</span><span class="value">${esc(value)}</span><span class="sub">${esc(sub)}</span></div>`;
}

function hbar(label, value, max) {
  return `<div class="hbar"><span>${esc(label)}</span><span class="track"><span class="fill" data-w="${Math.round((value / max) * 100)}"></span></span><span class="num">${value}</span></div>`;
}

function barChart(daily) {
  const W = 600, H = 200, padL = 28, padB = 22, padT = 8;
  const max = Math.max(1, ...daily.map(d => Math.max(d.registered, d.removed)));
  const step = niceStep(max);
  const top = Math.ceil(max / step) * step;
  const slot = (W - padL) / daily.length;
  const bw = Math.max(2, Math.min(14, slot / 2.6));
  const y = v => padT + (H - padT - padB) * (1 - v / top);
  let s = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Registrations and removals per day">`;
  for (let v = 0; v <= top; v += step) s += `<line class="axis" x1="${padL}" x2="${W}" y1="${y(v)}" y2="${y(v)}"/><text x="${padL - 6}" y="${y(v) + 3}" text-anchor="end">${v}</text>`;
  const labelEvery = Math.ceil(daily.length / 8);
  daily.forEach((d, i) => {
    const x = padL + i * slot + slot / 2;
    if (d.registered) s += `<rect class="bar-reg" x="${x - bw}" y="${y(d.registered)}" width="${bw}" height="${y(0) - y(d.registered)}"><title>${fmtDate(d.date)}: ${d.registered} registered</title></rect>`;
    if (d.removed) s += `<rect class="bar-rem" x="${x}" y="${y(d.removed)}" width="${bw}" height="${y(0) - y(d.removed)}"><title>${fmtDate(d.date)}: ${d.removed} removed</title></rect>`;
    if (i % labelEvery === 0 || i === daily.length - 1) {
      const dt = new Date(d.date + "T00:00:00Z");
      s += `<text x="${x}" y="${H - 6}" text-anchor="middle">${dt.getUTCDate()} ${dt.toLocaleString("en-IN", { month: "short", timeZone: "UTC" })}</text>`;
    }
  });
  return s + `</svg>`;
}

function niceStep(max) {
  const raw = max / 4;
  const pow = Math.pow(10, Math.floor(Math.log10(raw || 1)));
  const n = raw / pow;
  return Math.max(1, (n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10) * pow);
}

/* ---------- notifications ---------- */
async function notificationsPage() {
  const p = params();
  const status = p.get("status") || "", q = p.get("q") || "", page = Number(p.get("page") || 0);
  main().innerHTML = `<div class="page-head"><div><h1>Notifications</h1><p class="muted" id="smtp">Emails sent to patients when their record changes.</p></div></div>
    <div class="card">
      <form class="toolbar" id="nfilter">
        <label class="sr" for="nq">Search by recipient or subject</label>
        <input type="search" id="nq" name="q" placeholder="Search recipient or subject" value="${esc(q)}">
        <label class="sr" for="nstatus">Status</label>
        <select id="nstatus" name="status"><option value="">All statuses</option>${["SENT", "LOGGED", "FAILED", "GAVE_UP", "QUEUED"].map(s => `<option value="${s}" ${s === status ? "selected" : ""}>${s.replace("_", " ").toLowerCase()}</option>`).join("")}</select>
        <button class="btn" type="submit">Filter</button>
      </form>
      <div class="table-wrap"><table><thead><tr><th>When</th><th>To</th><th>Message</th><th>Status</th><th></th></tr></thead><tbody id="nrows"><tr><td colspan="5" class="empty">Loading…</td></tr></tbody></table></div>
      <div class="pager" id="npager"></div>
    </div>`;
  $("#nfilter").addEventListener("submit", e => {
    e.preventDefault();
    const np = new URLSearchParams();
    if ($("#nq").value.trim()) np.set("q", $("#nq").value.trim());
    if ($("#nstatus").value) np.set("status", $("#nstatus").value);
    location.hash = "#/notifications" + (np.toString() ? "?" + np : "");
  });
  const [data, stats] = await Promise.all([
    api(`/api/notifications?${new URLSearchParams({ status, q, page, size: 20 })}`),
    api("/api/notifications/stats"),
  ]);
  $("#smtp").innerHTML = stats.smtpConfigured ? "Emails sent to patients when their record changes. SMTP is connected."
    : `Emails sent to patients when their record changes. <strong>SMTP is not configured</strong>, so messages are recorded here (status “logged”) but not sent.`;
  const rows = $("#nrows");
  rows.innerHTML = data.items.length ? data.items.map(n => `<tr>
      <td class="small">${fmtTime(n.createdAt)}</td>
      <td>${esc(n.recipient)}</td>
      <td><button class="link" data-view="${esc(n.id)}">${esc(n.subject)}</button>${n.lastError ? `<div class="small owed">${esc(n.lastError)}</div>` : ""}</td>
      <td>${badge(n.status)}${n.attempts > 1 ? `<div class="muted small">${n.attempts} attempts</div>` : ""}</td>
      <td>${canWrite() && n.status !== "SENT" ? `<button class="btn sm" data-resend="${esc(n.id)}">Resend</button>` : ""}</td></tr>`).join("")
    : `<tr><td colspan="5" class="empty">${q || status ? "Nothing matches these filters." : "No notifications yet. They appear when patients are registered, updated or removed."}</td></tr>`;
  const byId = Object.fromEntries(data.items.map(n => [n.id, n]));
  $$("[data-view]", rows).forEach(b => b.addEventListener("click", () => {
    const n = byId[b.dataset.view];
    openModal(`<h2>${esc(n.subject)}</h2><p class="muted small">To ${esc(n.recipient)} · ${fmtTime(n.createdAt)} · ${badge(n.status)}</p><pre class="mail">${esc(n.body)}</pre>
      <div class="actions end"><button class="btn" data-close>Close</button></div>`);
  }));
  $$("[data-resend]", rows).forEach(b => b.addEventListener("click", async () => {
    b.disabled = true;
    try {
      const r = await api(`/api/notifications/${b.dataset.resend}/resend`, { method: "POST" });
      toast(r.status === "SENT" ? "Sent" : r.status === "LOGGED" ? "Recorded (SMTP not configured)" : "Still failing: " + (r.lastError || ""), r.status === "FAILED" || r.status === "GAVE_UP");
      route();
    } catch (e) {
      toast(e.message, true);
      b.disabled = false;
    }
  }));
  pager($("#npager"), data, n => {
    const np = params();
    np.set("page", n);
    location.hash = "#/notifications?" + np;
  });
}

/* ---------- system ---------- */
async function systemPage() {
  main().innerHTML = `<div class="page-head"><div><h1>System</h1><p class="muted">Background work between services. Both queues should normally be empty.</p></div>
    ${canWrite() ? `<button class="btn" id="retry-all">Retry now</button>` : ""}</div><p class="skeleton">Loading…</p>`;
  const b = await api("/api/patients/system/backlog");
  main().querySelector(".skeleton").outerHTML = `
    <div class="grid cols-4">
      ${stat("Events waiting for Kafka", String(b.eventsWaiting), b.oldestWaitingEvent ? "oldest " + ago(b.oldestWaitingEvent) : "all delivered")}
      ${stat("Billing calls waiting", String(b.billingTasksWaiting), b.billingTasksWaiting ? "retried automatically" : "nothing pending")}
      ${stat("Patients", count.format(b.patients), "in patient-service")}
      ${stat("Billing not open yet", String(b.billingPending), "accounts still pending")}
    </div>
    <section class="card gap-top"><h2>Waiting billing calls</h2>
      ${b.billingTasks.length ? `<div class="table-wrap"><table><thead><tr><th>Patient</th><th>Action</th><th>Attempts</th><th>Last error</th><th>Next try</th></tr></thead><tbody>
        ${b.billingTasks.map(t => `<tr><td><a href="#/patients/${esc(t.patientId)}">${esc(t.patientId.slice(0, 8))}</a></td><td>${esc(t.action)}</td><td>${t.attempts}</td><td class="small">${esc(t.lastError || "–")}</td><td class="small">${fmtTime(t.nextAttemptAt)}</td></tr>`).join("")}
      </tbody></table></div>` : `<p class="muted">None. Every billing account call has gone through.</p>`}
      <p class="muted small">Opening a billing account is retried with backoff (5 s up to 5 min) while billing-service is unreachable. Events are kept in an outbox and sent in order once Kafka is back.</p>
    </section>`;
  const r = $("#retry-all");
  if (r) r.addEventListener("click", async () => {
    r.disabled = true;
    try {
      const x = await api("/api/patients/system/retry", { method: "POST" });
      toast(`${x.billingTasksCompleted} billing call(s) done, ${x.eventsPublished} event(s) sent`);
      route();
    } catch (e) {
      toast(e.message, true);
      r.disabled = false;
    }
  });
}

/* ---------- users (admin) ---------- */
async function usersPage() {
  if (!isAdmin()) {
    main().innerHTML = `<div class="card"><h1>Users</h1><p class="muted">Only administrators can manage accounts.</p></div>`;
    return;
  }
  main().innerHTML = `<div class="page-head"><div><h1>Users</h1><p class="muted">Staff can register patients and handle billing. Viewers can only look. Only administrators can remove patients.</p></div>
    <button class="btn primary" id="new-user">+ New user</button></div><div class="card"><p class="skeleton">Loading…</p></div>`;
  $("#new-user").addEventListener("click", () => userForm());
  const users = await api("/auth/users");
  main().querySelector(".card").innerHTML = `<div class="table-wrap"><table><thead><tr><th>Name</th><th>Role</th><th class="hide-sm">Last sign-in</th><th>Status</th><th></th></tr></thead><tbody>
    ${users.map(u => `<tr><td><strong>${esc(u.name)}</strong><div class="muted small">${esc(u.email)}</div></td><td>${badge(u.role)}</td>
      <td class="hide-sm small">${u.lastLoginAt ? ago(u.lastLoginAt) : "never"}</td><td>${u.active ? badge("active") : badge("disabled", "off")}</td>
      <td><button class="btn sm" data-edit="${esc(u.id)}">Edit</button></td></tr>`).join("")}</tbody></table></div>`;
  const byId = Object.fromEntries(users.map(u => [u.id, u]));
  $$("[data-edit]").forEach(b => b.addEventListener("click", () => userForm(byId[b.dataset.edit])));
}

function userForm(u) {
  const editing = !!u;
  const self = editing && u.id === state.user.id;
  const m = openModal(`<h2>${editing ? "Edit " + esc(u.name) : "New user"}</h2>
    <form id="uform" novalidate>
      <p class="alert hidden" role="alert"></p>
      <div class="field"><label for="u-name">Name</label><input id="u-name" name="name" value="${esc(u ? u.name : "")}"><span class="err" data-for="name"></span></div>
      ${editing ? `<p class="muted small">${esc(u.email)}</p>` : `<div class="field"><label for="u-email">Email</label><input id="u-email" name="email" type="email" autocomplete="off"><span class="err" data-for="email"></span></div>`}
      <div class="field"><label for="u-role">Role</label><select id="u-role" name="role" ${self ? "disabled" : ""}>
        ${["STAFF", "VIEWER", "ADMIN"].map(r => `<option value="${r}" ${u && u.role === r ? "selected" : ""}>${r.toLowerCase()}</option>`).join("")}</select>
        ${self ? `<span class="hint">You can't change your own role.</span>` : ""}<span class="err" data-for="role"></span></div>
      <div class="field"><label for="u-pw">${editing ? "New password" : "Password"} ${editing ? `<span class="muted">(leave empty to keep)</span>` : ""}</label><input id="u-pw" name="password" type="password" autocomplete="new-password"><span class="hint">At least 8 characters.</span><span class="err" data-for="password"></span></div>
      ${editing && !self ? `<label class="actions"><input type="checkbox" name="active" ${u.active ? "checked" : ""} class="check"> Account active</label><span class="err" data-for="active"></span>` : ""}
      <div class="actions end top-gap"><button type="button" class="btn" data-close>Cancel</button><button type="submit" class="btn primary">${editing ? "Save" : "Create user"}</button></div>
    </form>`, { narrow: true });
  $("#uform", m).addEventListener("submit", async e => {
    e.preventDefault();
    const form = e.currentTarget;
    const d = formData(form);
    if (editing && !d.password) delete d.password;
    const r = await submitting(form, () => editing ? api("/auth/users/" + u.id, { method: "PATCH", body: d }) : api("/auth/users", { method: "POST", body: d }));
    if (!r) return;
    closeModal();
    toast(editing ? "Saved" : "User created");
    route();
  });
}

/* ---------- account ---------- */
async function accountPage() {
  const me = await api("/auth/me");
  main().innerHTML = `<div class="page-head"><div><h1>Your account</h1><p class="muted">${esc(me.email)} · ${badge(me.role)}</p></div>
    <button class="btn" id="logout">Sign out</button></div>
    <div class="grid cols-2"><section class="card"><h2>Change password</h2>
      <form id="pwform" novalidate>
        <p class="alert hidden" role="alert"></p>
        <div class="field"><label for="cur">Current password</label><input id="cur" name="currentPassword" type="password" autocomplete="current-password"><span class="err" data-for="currentPassword"></span></div>
        <div class="field"><label for="npw">New password</label><input id="npw" name="newPassword" type="password" autocomplete="new-password"><span class="hint">At least 8 characters. Other sessions are signed out.</span><span class="err" data-for="newPassword"></span></div>
        <button class="btn primary" type="submit">Change password</button>
      </form></section>
      <section class="card"><h2>What you can do</h2><p>${me.role === "ADMIN" ? "Everything, including removing patients and managing users." : me.role === "STAFF" ? "Register and edit patients, add charges and record payments." : "View patients, billing, the dashboard and notifications. Ask an administrator if you need to make changes."}</p>
      <p class="muted small">Signed in since ${fmtTime(me.lastLoginAt)}.</p></section></div>`;
  $("#logout").addEventListener("click", () => logout());
  $("#pwform").addEventListener("submit", async e => {
    e.preventDefault();
    const form = e.currentTarget;
    const r = await submitting(form, () => api("/auth/password", { method: "PUT", body: formData(form) }));
    if (!r) return;
    saveSession(r);
    form.reset();
    toast("Password changed");
  });
}

/* ---------- start ---------- */
(async function start() {
  try {
    state.config = await api("/auth/config", { auth: false });
  } catch { /* keep defaults */ }
  const t = sessionStorage.getItem("carenet.token");
  if (t) {
    state.token = t;
    try {
      state.user = await api("/auth/me");
      sessionStorage.setItem("carenet.user", JSON.stringify(state.user));
      enterApp();
      return;
    } catch {
      state.token = null;
    }
  }
  showLogin();
})();
