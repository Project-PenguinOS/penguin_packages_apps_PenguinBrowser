/*
 * Copyright (C) 2026 The PenguinOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

// The chrome and browser objects of an extension. The app calls this function with what it knows of the extension,
// in the pages and the worker of the extension, and in its own world on web pages.
(function (setup) {
'use strict';
const root = globalThis;
if (root.chrome?.runtime?.id) return;
const worker = typeof document === 'undefined';
const content = setup.content;
const manifest = setup.manifest;
const context = Math.random().toString(36).slice(2) + Date.now().toString(36);
const report = e => setTimeout(() => { throw e; });

// Asking the app. Web pages have the app's handler in the world of the extension; its own pages reach it through a
// script in that world, and its worker through the page that started it.
const waiting = new Map();
let count = 0;
const answered = text => {
    const end = text.indexOf('\n'), n = +text.slice(0, end), done = waiting.get(n);
    waiting.delete(n);
    done?.(text.slice(end + 1) || '{"e":"gone"}');
};
const numbered = send => text => new Promise(done => { waiting.set(++count, done); send(count + '\n' + text); });
let post;
if (content) {
    // WebKit's handler gives a promise. The WebView's object, which has the same name, sends a message back.
    const handler = root.webkit?.messageHandlers?.[setup.handler], app = root[setup.handler];
    if (handler) post = text => handler.postMessage('c' + text);
    else {
        app.addEventListener('message', e => answered(e.data));
        post = numbered(text => app.postMessage('c' + text));
    }
    root.__tell = (...a) => say('ran', a);
    // insertCSS reaches into the shadow roots of the extension too.
    const roots = root.__roots = new Set(), attach = Element.prototype.attachShadow;
    Element.prototype.attachShadow = function (options) {
        const r = attach.call(this, options);
        roots.add(r);
        r.adoptedStyleSheets = [...root.__styles?.values() ?? []];
        return r;
    };
    let told = false;
    document.addEventListener('securitypolicyviolation', e => {
        if (told || !e.blockedURI.startsWith(base.slice(0, -1)) || !/^(frame|child|default)-src/.test(e.violatedDirective)) return;
        told = true;
        call('framed').catch(() => {});
    });
} else {
    let send;
    if (worker) {
        let port, early = [];
        root.addEventListener('message', e => {
            e.stopImmediatePropagation();
            port = e.ports[0];
            port.onmessage = m => answered(m.data);
            early.forEach(t => port.postMessage(t));
        }, { once: true });
        send = text => port ? port.postMessage(text) : early.push(text);
    } else {
        const answer = root;
        answer.addEventListener('penguin-answer', e => { e.stopImmediatePropagation(); answered(e.detail); });
        send = text => answer.dispatchEvent(new CustomEvent('penguin-ask', { detail: text }));
    }
    post = numbered(send);
}
const top = worker || (() => { try { return root === root.top; } catch { return false; } })();
const frame = root.__frame ?? (top ? 0 : 1 + Math.floor(Math.random() * 1e9));
let greeted = false;
const say = (m, a) => post(JSON.stringify({ c: context, m, a }));
function call(m, a = []) {
    declare();
    if (!greeted) { greeted = true; say('hi', [root.location.href, frame]); }
    return say(m, a).then(r => {
        r = JSON.parse(r);
        if ('e' in r) throw new Error(r.e);
        return r.v;
    });
}

let lastError;
function settle(back, error, value) {
    lastError = error ? { message: error.message } : undefined;
    try { error ? back() : back(value); } catch (e) { report(e); }
    lastError = undefined;
}
// A function of the interface: it gives a promise, or calls back if its last argument is a function.
const plain = run => function (...a) {
    const back = typeof a[a.length - 1] === 'function' ? a.pop() : null;
    let p;
    try { p = Promise.resolve(run(...a)); } catch (e) { p = Promise.reject(e); }
    if (!back) return p;
    p.then(v => settle(back, null, v), e => settle(back, e));
};
const ask = m => plain((...a) => call(m, a));

// Events. The app gets to know what is listened to, and answers one request at a time with what happened.
const events = new Map();
let told = false, listening = false, stopped = false;
function tell() {
    if (told) return;
    told = true;
    queueMicrotask(declare);
    listen();
}
// What is called next may already cause the events, so this goes first.
function declare() {
    if (!told) return;
    told = false;
    call('on', [[...events].filter(([, e]) => e.host && e.hasListeners()).map(([n]) => n)]).catch(() => {});
}
async function listen() {
    if (listening) return;
    listening = true;
    stopped = false;
    while (!stopped) {
        let news;
        try { news = await call('wait'); } catch { break; }
        if (!news) break;
        for (const n of news) try { take(n); } catch (e) { report(e); }
    }
    listening = false;
}
class Event {
    #all = new Map();
    constructor(name, match) {
        this.name = name;
        this.match = match;
        this.host = !!name;
        if (name) events.set(name, this);
    }
    addListener(f, filter) {
        if (typeof f !== 'function') throw new TypeError('A listener must be a function');
        this.#all.set(f, filter);
        if (this.host) tell();
    }
    removeListener(f) { if (this.#all.delete(f) && this.host) tell(); }
    hasListener(f) { return this.#all.has(f); }
    hasListeners() { return this.#all.size > 0; }
    fire(...a) {
        const out = [];
        for (const [f, filter] of [...this.#all]) {
            if (filter && this.match && !this.match(filter, a)) continue;
            try { out.push(f(...a)); } catch (e) { report(e); }
        }
        return out;
    }
}

function take(n) {
    if (n.p) {
        const port = ports.get(n.p);
        if (!port) return;
        if (n.x) port.end(); else port.onMessage.fire(n.m, port);
        return;
    }
    if (n.run) {
        let v;
        try { v = (0, eval)(n.run); } catch (e) { report(e); }
        Promise.resolve(v).then(v => call('ran', [n.r, v]), () => call('ran', [n.r]));
        return;
    }
    if (n.e === 'runtime.onConnect') {
        const [id, name, sender] = n.a;
        const port = new Port(id, name, sender);
        events.get(n.e).fire(port);
        return;
    }
    if (n.e === 'runtime.onMessage') return hear(n);
    if (n.e === 'storage.onChanged') return changed(...n.a);
    events.get(n.e)?.fire(...n.a);
}

function hear({ a: [message, sender], r }) {
    let done = false, later = false, promises = 0;
    const answer = v => { if (!done) { done = true; call('answer', [r, { v }]).catch(() => {}); } };
    for (const out of events.get('runtime.onMessage').fire(message, sender, answer)) {
        if (out === true) later = true;
        else if (typeof out?.then === 'function') {
            promises++;
            out.then(v => { promises--; if (v !== undefined || !later && !promises) answer(v); },
                e => { if (!done) { done = true; call('answer', [r, { e: String(e?.message ?? e) }]).catch(() => {}); } });
        }
    }
    if (!done && !later && !promises) call('answer', [r]).catch(() => {});
}

const ports = new Map();
class Port {
    #id;
    #open = true;
    constructor(id, name, sender) {
        this.#id = id;
        this.name = name;
        if (sender) this.sender = sender;
        this.onMessage = new Event();
        this.onDisconnect = new Event();
        ports.set(id, this);
        listen();
    }
    postMessage(m) {
        if (!this.#open) throw new Error('Attempting to use a disconnected port object');
        call('port', [this.#id, m === undefined ? null : m]).catch(() => {});
    }
    disconnect() {
        if (!this.#open) return;
        this.#open = false;
        ports.delete(this.#id);
        call('unport', [this.#id]).catch(() => {});
    }
    end() {
        if (!this.#open) return;
        this.#open = false;
        ports.delete(this.#id);
        this.onDisconnect.fire(this);
    }
}
let portCount = 0;
function connect(m, args) {
    const id = context + ':' + ++portCount;
    const options = args[args.length - 1];
    const port = new Port(id, options && typeof options === 'object' ? options.name ?? '' : '');
    call(m, [id, port.name, ...args]).catch(e => {
        lastError = { message: e.message };
        port.error = lastError;
        port.end();
        lastError = undefined;
    });
    return port;
}

// Values are kept as text, which the app stores without reading.
const unpack = o => Object.fromEntries(Object.entries(o).map(([k, v]) => [k, JSON.parse(v)]));
function area(name) {
    return {
        get: plain(async keys => {
            const list = keys == null ? null : typeof keys === 'string' ? [keys] : Array.isArray(keys) ? keys : Object.keys(keys);
            const found = unpack(await call('storage.get', [name, list]));
            return keys && typeof keys === 'object' && !Array.isArray(keys) ? { ...keys, ...found } : found;
        }),
        set: plain(items => {
            const o = {};
            for (const [k, v] of Object.entries(items)) { const t = JSON.stringify(v); if (t !== undefined) o[k] = t; }
            return call('storage.set', [name, o]);
        }),
        remove: plain(keys => call('storage.remove', [name, [].concat(keys)])),
        clear: plain(() => call('storage.clear', [name])),
        getKeys: plain(() => call('storage.keys', [name])),
        getBytesInUse: plain(keys => call('storage.size', [name, keys == null ? null : [].concat(keys)])),
        setAccessLevel: plain(o => call('storage.access', [name, o.accessLevel])),
        onChanged: new Event(),
    };
}
function changed(news, name) {
    const out = {};
    for (const [k, c] of Object.entries(news)) {
        out[k] = {};
        if ('o' in c) out[k].oldValue = JSON.parse(c.o);
        if ('n' in c) out[k].newValue = JSON.parse(c.n);
    }
    api.storage[name].onChanged.fire(out);
    events.get('storage.onChanged').fire(out, name);
}

function getMessage(name, args) {
    const m = setup.words;
    const special = {
        '@@extension_id': setup.id, '@@ui_locale': setup.locale.replace('-', '_'), '@@bidi_dir': setup.rtl ? 'rtl' : 'ltr',
        '@@bidi_reversed_dir': setup.rtl ? 'ltr' : 'rtl', '@@bidi_start_edge': setup.rtl ? 'right' : 'left', '@@bidi_end_edge': setup.rtl ? 'left' : 'right',
    };
    const text = special[name] ?? m[String(name).toLowerCase()];
    if (text === undefined) return '';
    const list = args == null ? [] : [].concat(args);
    return text.replace(/\$(\$+|[1-9])/g, (_, k) => k[0] === '$' ? k : list[k - 1] ?? '');
}

const base = setup.base + '/', real = `chrome-extension://${setup.id}/`;
const getURL = path => base + String(path ?? '').replace(/^\//, '');
const whole = u => (/^[a-z][a-z0-9+.-]*:/i.test(u) ? u : new URL(u, worker || content ? base : root.location.href).href).replace(base, real);

function send(target, args) {
    let [a, b] = args;
    if (args.length > 1 && (a == null || typeof a === 'string' && (args.length > 2 || /^[a-p]{32}$/.test(a) || typeof b !== 'object'))) { target = a; a = b; }
    return call('runtime.sendMessage', [target ?? setup.id, a === undefined ? null : a]);
}
const onMessage = new Event('runtime.onMessage'), onConnect = new Event('runtime.onConnect');
const runtime = {
    id: setup.id,
    getURL,
    getManifest: () => structuredClone(manifest),
    getPlatformInfo: plain(async () => ({ os: 'android', arch: 'arm64', nacl_arch: 'arm' })),
    sendMessage: plain((...a) => send(null, a)),
    connect: (...a) => connect('runtime.connect', a),
    onMessage, onConnect,
    OnInstalledReason: { INSTALL: 'install', UPDATE: 'update', CHROME_UPDATE: 'chrome_update', SHARED_MODULE_UPDATE: 'shared_module_update' },
    PlatformOs: { MAC: 'mac', WIN: 'win', ANDROID: 'android', CROS: 'cros', LINUX: 'linux', OPENBSD: 'openbsd' },
    PlatformArch: { ARM: 'arm', ARM64: 'arm64', X86_32: 'x86-32', X86_64: 'x86-64' },
    ContextType: { TAB: 'TAB', POPUP: 'POPUP', BACKGROUND: 'BACKGROUND', OFFSCREEN_DOCUMENT: 'OFFSCREEN_DOCUMENT', SIDE_PANEL: 'SIDE_PANEL' },
};
Object.defineProperty(runtime, 'lastError', { get: () => lastError, enumerable: true });
const i18n = {
    getMessage,
    getUILanguage: () => setup.locale,
    getAcceptLanguages: plain(async () => [setup.locale]),
    detectLanguage: plain(async () => ({ isReliable: false, languages: [] })),
};
const api = { runtime, i18n };
const has = p => manifest.permissions?.includes(p) || manifest.optional_permissions?.includes(p);
const fill = (space, names, more) => { api[space] = { ...Object.fromEntries(names.split(' ').filter(Boolean).map(n => [n, ask(space + '.' + n)])), ...more }; };
const on = (space, names, match) => { for (const n of names.split(' ')) api[space][n] = new Event(space + '.' + n, match); };

if (has('storage')) {
    api.storage = { local: area('local'), sync: area('sync'), session: area('session'), managed: area('managed'), onChanged: new Event('storage.onChanged'),
        AccessLevel: { TRUSTED_CONTEXTS: 'TRUSTED_CONTEXTS', TRUSTED_AND_UNTRUSTED_CONTEXTS: 'TRUSTED_AND_UNTRUSTED_CONTEXTS' } };
    Object.assign(api.storage.local, { QUOTA_BYTES: 10485760 });
    Object.assign(api.storage.sync, { QUOTA_BYTES: 102400, QUOTA_BYTES_PER_ITEM: 8192, MAX_ITEMS: 512, MAX_WRITE_OPERATIONS_PER_HOUR: 1800, MAX_WRITE_OPERATIONS_PER_MINUTE: 120 });
    Object.assign(api.storage.session, { QUOTA_BYTES: 10485760 });
    for (const n of ['local', 'sync', 'session', 'managed']) {
        // Listening to one area needs the app's event too.
        const e = api.storage[n].onChanged, add = e.addListener.bind(e);
        e.addListener = f => { add(f); api.storage.onChanged.addListener(quiet); };
    }
}
function quiet() {}
api.extension = {
    getURL, inIncognitoContext: !!setup.private, onMessage, onConnect, sendMessage: runtime.sendMessage, connect: runtime.connect,
    isAllowedIncognitoAccess: ask('extension.isAllowedIncognitoAccess'), isAllowedFileSchemeAccess: plain(async () => false),
};
Object.defineProperty(api.extension, 'lastError', { get: () => lastError });

if (!content) {
    // Which addresses a listener wants to hear of.
    const fits = ({ url }, [d]) => !url || url.some(f => {
        const u = new URL(d.url), h = u.hostname;
        return Object.entries(f).every(([k, v]) =>
            k === 'hostEquals' ? h === v : k === 'hostSuffix' ? h.endsWith(v) : k === 'hostPrefix' ? h.startsWith(v) : k === 'hostContains' ? ('.' + h).includes(v) :
            k === 'pathEquals' ? u.pathname === v : k === 'pathPrefix' ? u.pathname.startsWith(v) : k === 'pathSuffix' ? u.pathname.endsWith(v) : k === 'pathContains' ? u.pathname.includes(v) :
            k === 'urlEquals' ? d.url === v : k === 'urlPrefix' ? d.url.startsWith(v) : k === 'urlSuffix' ? d.url.endsWith(v) : k === 'urlContains' ? d.url.includes(v) :
            k === 'urlMatches' || k === 'originAndPathMatches' ? new RegExp(v).test(d.url) : k === 'schemes' ? v.includes(u.protocol.slice(0, -1)) : true);
    });
    Object.assign(runtime, {
        openOptionsPage: ask('runtime.openOptionsPage'), reload: ask('runtime.reload'), getContexts: ask('runtime.getContexts'),
        setUninstallURL: plain(async () => {}), requestUpdateCheck: plain(async () => ({ status: 'no_update' })),
        getBackgroundPage: plain(async () => setup.background ? root : null),
        sendNativeMessage: plain(async () => { throw new Error('Specified native messaging host not found.'); }),
        connectNative: () => connect('runtime.connectNative', []),
    });
    on('runtime', 'onInstalled onStartup onSuspend onSuspendCanceled onUpdateAvailable onMessageExternal onConnectExternal');
    api.extension.getViews = () => worker ? [] : [root];
    api.extension.getBackgroundPage = () => setup.background ? root : null;

    fill('tabs', 'get getCurrent query update remove reload duplicate move discard goBack goForward captureVisibleTab getZoom highlight', {
        TAB_ID_NONE: -1,
        TabStatus: { UNLOADED: 'unloaded', LOADING: 'loading', COMPLETE: 'complete' },
        create: plain(o => call('tabs.create', [o?.url ? { ...o, url: whole(o.url) } : o ?? {}])),
        sendMessage: plain((id, message, options) => call('tabs.sendMessage', [id, message === undefined ? null : message, options ?? {}])),
        connect: (id, options) => connect('tabs.connect', [id, options ?? {}]),
        detectLanguage: plain(async () => 'und'), setZoom: plain(async () => {}), group: ask('tabs.group'), ungroup: plain(async () => {}),
        executeScript: plain((...a) => call('tabs.executeScript', typeof a[0] === 'number' ? a : [null, a[a.length - 1]])),
        insertCSS: plain((...a) => call('tabs.insertCSS', typeof a[0] === 'number' ? a : [null, a[a.length - 1]])),
        removeCSS: plain((...a) => call('tabs.removeCSS', typeof a[0] === 'number' ? a : [null, a[a.length - 1]])),
    });
    // Without a tab, the first argument is the change.
    for (const [n, i] of [['update', 1], ['reload', 0], ['captureVisibleTab', 0], ['getZoom', 0], ['discard', 0], ['goBack', 0], ['goForward', 0]]) {
        const all = api.tabs[n];
        api.tabs[n] = (...a) => typeof a[0] === 'number' || a[0] == null && a.length > 1 && typeof a[0] !== 'function' ? all(...a) : all(null, ...a);
    }
    on('tabs', 'onCreated onUpdated onRemoved onActivated onReplaced onHighlighted onMoved onAttached onDetached onZoomChange');
    fill('windows', 'get getCurrent getLastFocused getAll create update remove', { WINDOW_ID_NONE: -1, WINDOW_ID_CURRENT: -2, WindowType: { NORMAL: 'normal', POPUP: 'popup' } });
    on('windows', 'onCreated onRemoved onFocusChanged onBoundsChanged');
    fill('permissions', 'contains getAll request remove');
    on('permissions', 'onAdded onRemoved');
    fill('commands', 'getAll');
    on('commands', 'onCommand onChanged');
    fill('management', 'getSelf uninstallSelf');

    async function picture(o) {
        const png = async image => {
            const c = worker ? new OffscreenCanvas(image.width, image.height) : Object.assign(document.createElement('canvas'), { width: image.width, height: image.height });
            c.getContext('2d').putImageData(image, 0, 0);
            if (!worker) return c.toDataURL();
            const b = new Uint8Array(await (await c.convertToBlob()).arrayBuffer());
            let s = '';
            for (let i = 0; i < b.length; i += 8192) s += String.fromCharCode(...b.subarray(i, i + 8192));
            return 'data:image/png;base64,' + btoa(s);
        };
        const largest = m => m[Object.keys(m).sort((a, b) => b - a)[0]];
        const { imageData, path, ...rest } = o;
        if (imageData) rest.path = await png(typeof imageData.width === 'number' ? imageData : largest(imageData));
        else if (path) rest.path = whole(typeof path === 'string' ? path : largest(path));
        return call('action.setIcon', [rest]);
    }
    for (const n of ['action', 'browser_action', 'page_action']) {
        if (!manifest[n]) continue;
        const space = n === 'action' ? n : n.split('_')[0] + 'Action';
        api[space] = { setIcon: plain(picture), onClicked: new Event('action.onClicked') };
        for (const f of ['setTitle', 'getTitle', 'setPopup', 'getPopup', 'setBadgeText', 'getBadgeText', 'setBadgeBackgroundColor', 'getBadgeBackgroundColor', 'setBadgeTextColor', 'getBadgeTextColor', 'enable', 'disable', 'isEnabled', 'openPopup', 'getUserSettings'])
            api[space][f] = ask('action.' + f);
        if (n === 'page_action') Object.assign(api[space], { show: ask('action.enable'), hide: ask('action.disable') });
    }
    if (has('scripting')) {
        const names = 'insertCSS removeCSS registerContentScripts unregisterContentScripts updateContentScripts getRegisteredContentScripts';
        fill('scripting', names, {
            ExecutionWorld: { ISOLATED: 'ISOLATED', MAIN: 'MAIN' },
            executeScript: plain(({ func, function: old, ...o }) => call('scripting.executeScript', [func || old ? { ...o, func: String(func ?? old) } : o])),
        });
    }
    if (has('alarms')) {
        fill('alarms', 'get getAll clear clearAll', { create: plain((...a) => call('alarms.create', typeof a[0] === 'string' ? a : ['', a[a.length - 1]])) });
        on('alarms', 'onAlarm');
    }
    for (const n of ['contextMenus', 'menus']) if (has(n)) {
        let count = 0;
        const clicks = new Map();
        const own = new Event('contextMenus.onClicked');
        api[n] = {
            ACTION_MENU_TOP_LEVEL_LIMIT: 6, onClicked: own,
            ContextType: Object.fromEntries('all page frame selection link editable image video audio launcher browser_action page_action action'.split(' ').map(c => [c.toUpperCase(), c])),
            create(o, back) {
                const { onclick, ...item } = o;
                item.id ??= 'item-' + ++count;
                if (onclick) { clicks.set(item.id, onclick); own.addListener(clicked); }
                call('contextMenus.create', [item]).then(() => back && settle(back), e => back && settle(back, e));
                return item.id;
            },
            update: plain((id, { onclick, ...o }) => { if (onclick) clicks.set(id, onclick); return call('contextMenus.update', [id, o]); }),
            remove: ask('contextMenus.remove'), removeAll: ask('contextMenus.removeAll'),
        };
        const clicked = (info, tab) => clicks.get(info.menuItemId)?.(info, tab);
    }
    if (has('cookies')) { fill('cookies', 'get getAll set remove getAllCookieStores'); on('cookies', 'onChanged'); }
    if (has('notifications')) {
        fill('notifications', 'clear getAll', {
            create: plain((...a) => call('notifications.create', typeof a[0] === 'string' ? a : [null, a[a.length - 1]])),
            update: plain((id, o) => call('notifications.create', [id, o]).then(() => true)), getPermissionLevel: plain(async () => 'granted'),
            TemplateType: { BASIC: 'basic', IMAGE: 'image', LIST: 'list', PROGRESS: 'progress' }, PermissionLevel: { GRANTED: 'granted', DENIED: 'denied' },
        });
        on('notifications', 'onClicked onClosed onButtonClicked onShown');
    }
    if (has('downloads')) {
        fill('downloads', 'search erase cancel pause resume open show showDefaultFolder', {
            download: plain(async o => {
                if (o.url.startsWith('blob:')) {
                    const b = await (await fetch(o.url)).blob();
                    o = { ...o, url: await new Promise((yes, no) => { const r = new FileReader(); r.onload = () => yes(r.result); r.onerror = no; r.readAsDataURL(b); }) };
                }
                return call('downloads.download', [o]);
            }),
        });
        on('downloads', 'onCreated onChanged onErased onDeterminingFilename');
    }
    if (has('webNavigation')) {
        fill('webNavigation', 'getFrame getAllFrames');
        on('webNavigation', 'onBeforeNavigate onCommitted onDOMContentLoaded onCompleted onErrorOccurred onHistoryStateUpdated onReferenceFragmentUpdated onCreatedNavigationTarget onTabReplaced', fits);
    }
    const types = ['main_frame', 'sub_frame', 'stylesheet', 'script', 'image', 'font', 'object', 'xmlhttprequest', 'ping', 'csp_report', 'media', 'websocket', 'other'];
    const names = (...l) => Object.fromEntries(l.map(t => [t.replace(/[A-Z]/g, '_$&').toUpperCase(), t]));
    if (has('webRequest')) {
        // The engine tells of no request, so these never happen.
        api.webRequest = { MAX_HANDLER_BEHAVIOR_CHANGED_CALLS_PER_10_MINUTES: 20, handlerBehaviorChanged: plain(async () => {}), ResourceType: names(...types),
            OnBeforeSendHeadersOptions: { EXTRA_HEADERS: 'extraHeaders' }, OnHeadersReceivedOptions: { EXTRA_HEADERS: 'extraHeaders' }, OnSendHeadersOptions: { EXTRA_HEADERS: 'extraHeaders' } };
        for (const n of 'onBeforeRequest onBeforeSendHeaders onSendHeaders onHeadersReceived onAuthRequired onResponseStarted onBeforeRedirect onCompleted onErrorOccurred onActionIgnored'.split(' ')) api.webRequest[n] = new Event();
    }
    if (['declarativeNetRequest', 'declarativeNetRequestWithHostAccess', 'declarativeNetRequestFeedback'].some(has)) {
        fill('declarativeNetRequest', 'updateEnabledRulesets getEnabledRulesets updateDynamicRules getDynamicRules updateSessionRules getSessionRules getAvailableStaticRuleCount isRegexSupported updateStaticRules getDisabledRuleIds', {
            setExtensionActionOptions: plain(async () => {}), getMatchedRules: plain(async () => ({ rulesMatchedInfo: [] })), onRuleMatchedDebug: new Event(),
            DYNAMIC_RULESET_ID: '_dynamic', SESSION_RULESET_ID: '_session', GUARANTEED_MINIMUM_STATIC_RULES: 30000, MAX_NUMBER_OF_DYNAMIC_RULES: 30000, MAX_NUMBER_OF_SESSION_RULES: 5000,
            MAX_NUMBER_OF_UNSAFE_DYNAMIC_RULES: 5000, MAX_NUMBER_OF_UNSAFE_SESSION_RULES: 5000, MAX_NUMBER_OF_REGEX_RULES: 1000, MAX_NUMBER_OF_STATIC_RULESETS: 100, MAX_NUMBER_OF_ENABLED_STATIC_RULESETS: 50,
            MAX_NUMBER_OF_DYNAMIC_AND_SESSION_RULES: 30000, GETMATCHEDRULES_QUOTA_INTERVAL: 10, MAX_GETMATCHEDRULES_CALLS_PER_INTERVAL: 20,
            RuleActionType: names('block', 'redirect', 'allow', 'upgradeScheme', 'modifyHeaders', 'allowAllRequests'), DomainType: names('firstParty', 'thirdParty'),
            HeaderOperation: names('append', 'set', 'remove'), ResourceType: names(...types), RequestMethod: names('connect', 'delete', 'get', 'head', 'options', 'other', 'patch', 'post', 'put'),
            UnsupportedRegexReason: { SYNTAX_ERROR: 'syntaxError', MEMORY_LIMIT_EXCEEDED: 'memoryLimitExceeded' },
        });
    }
    if (has('offscreen')) fill('offscreen', 'createDocument closeDocument hasDocument', { Reason: Object.fromEntries('TESTING AUDIO_PLAYBACK IFRAME_SCRIPTING DOM_SCRAPING BLOBS DOM_PARSER USER_MEDIA DISPLAY_MEDIA WEB_RTC CLIPBOARD LOCAL_STORAGE WORKERS BATTERY_STATUS MATCH_MEDIA GEOLOCATION'.split(' ').map(n => [n, n])) });
    if (has('sidePanel')) fill('sidePanel', 'open setOptions getOptions', { setPanelBehavior: ask('sidePanel.setPanelBehavior'), getPanelBehavior: ask('sidePanel.getPanelBehavior') });
    if (has('idle')) { api.idle = { queryState: plain(async () => 'active'), setDetectionInterval() {}, IdleState: { ACTIVE: 'active', IDLE: 'idle', LOCKED: 'locked' } }; on('idle', 'onStateChanged'); }

    if (worker) {
        // What a service worker has and another worker has not.
        const life = name => { const e = new root.Event(name); e.waitUntil = p => Promise.resolve(p).catch(report); root.dispatchEvent(e); };
        root.skipWaiting = async () => {};
        root.clients = { claim: async () => {}, matchAll: async () => [], get: async () => undefined, openWindow: url => api.tabs.create({ url }) };
        root.registration = Object.assign(new EventTarget(), { scope: base, active: { state: 'activated', scriptURL: getURL(manifest.background.service_worker) }, update: async () => {}, unregister: async () => false });
        root.ServiceWorkerGlobalScope ??= root.constructor;
        root.__started = () => { delete root.__started; for (const n of ['install', 'activate']) life(n); call('ready'); };
    } else {
        root.close = () => call('close');
        if (setup.background && top) root.addEventListener('load', () => call('ready'));
    }
}

if (!worker) {
    root.addEventListener('pagehide', () => { if (greeted) { stopped = true; say('bye'); greeted = false; for (const p of [...ports.values()]) p.end(); } });
    root.addEventListener('pageshow', e => { if (e.persisted && [...events.values()].some(x => x.host && x.hasListeners())) tell(); });
}
root.chrome = api;
root.browser = api;
})
