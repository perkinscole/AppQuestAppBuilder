// AppVenture additions to App Inventor.
// Released under the Apache License, Version 2.0
// http://www.apache.org/licenses/LICENSE-2.0
//
// Runs inside the editor page. It draws the AppVenture bar (who else is in the
// project, the Share button, the teacher dashboard link) and keeps everyone
// who has the same project open in step with each other.
//
// How live editing works
//   * Blocks: every Blockly change event is sent to the other browsers, which
//     replay it on their own copy of the workspace.
//   * Designer: the GWT side (AqDesignerSync.java) reports each property edit,
//     add, move, rename and delete as a small operation, replayed the same way.
//   * Each browser still saves the project through App Inventor's normal
//     auto-save, so the server always has a complete project.
//   * Someone joining asks a person already in the project for its exact
//     current state, so nothing typed in the last few seconds is missed.
(function () {
  'use strict';

  var AQ = window.AQCollab = {};
  var bridge = null;          // window.AQBridge, set up by AqBridge.java
  var me = null;              // /aq/api/me
  var room = null;            // the project we are connected to
  var visited = {};           // project id -> true once opened in this page
  var remoteDepth = 0;        // > 0 while applying someone else's change
  var remoteCounter = 0;
  var clientId = randomId();

  // Blockly events that change the saved blocks. Everything else (selection,
  // scrolling, opening a flyout) stays local.
  var BLOCK_EVENTS = {
    create: 1, 'delete': 1, change: 1, move: 1,
    var_create: 1, var_delete: 1, var_rename: 1,
    comment_create: 1, comment_delete: 1, comment_change: 1, comment_move: 1
  };
  var COLORS = ['#5b3fd6', '#d9480f', '#0b7285', '#a61e4d', '#2b8a3e', '#e67700',
    '#1864ab', '#862e9c', '#5c940d', '#c92a2a'];

  function randomId() {
    var chars = 'abcdefghijklmnopqrstuvwxyz0123456789', out = '';
    var bytes = new Uint8Array(16);
    window.crypto.getRandomValues(bytes);
    for (var i = 0; i < bytes.length; i++) { out += chars[bytes[i] % chars.length]; }
    return out;
  }

  function el(tag, props, children) {
    var node = document.createElement(tag);
    Object.keys(props || {}).forEach(function (k) {
      if (k === 'text') { node.textContent = props[k]; }
      else if (k.slice(0, 2) === 'on') { node[k] = props[k]; }
      else { node.setAttribute(k, props[k]); }
    });
    (children || []).forEach(function (c) { if (c) { node.appendChild(c); } });
    return node;
  }

  function api(path, body) {
    var options = body === undefined ? {} : {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-AppQuest': '1' },
      body: JSON.stringify(body)
    };
    return fetch('/aq/api/' + path, options).then(function (res) {
      return res.json().then(function (data) {
        if (!res.ok) { throw new Error(data.error || 'Something went wrong.'); }
        return data;
      });
    });
  }

  // ------------------------------------------------------------------ UI

  var bar, peopleBox, shareButton, toastBox, banner;

  function buildBar() {
    bar = el('div', { id: 'aq-bar' });
    peopleBox = el('div', { id: 'aq-people' });
    shareButton = el('button', { type: 'button', id: 'aq-share', text: 'Share',
      title: 'Work on this project with other people, or show it to them',
      onclick: openShareDialog });
    bar.appendChild(peopleBox);
    bar.appendChild(shareButton);
    toastBox = el('div', { id: 'aq-toasts', 'aria-live': 'polite' });
    document.body.appendChild(bar);
    document.body.appendChild(toastBox);
    renderBar();
  }

  function initials(name) {
    var parts = String(name).trim().split(/\s+/);
    return ((parts[0] || '?')[0] + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase();
  }

  function renderBar() {
    if (!bar) { return; }
    var viewing = bridge && bridge.readOnly;
    peopleBox.textContent = '';
    var others = room ? Object.keys(room.members).filter(function (id) { return id !== clientId; }) : [];
    others.forEach(function (id) {
      var m = room.members[id];
      peopleBox.appendChild(el('span', {
        'class': 'aq-avatar', text: initials(m.name),
        style: 'background:' + COLORS[m.color % COLORS.length],
        title: m.name + (m.canEdit ? ' is working on this project' : ' is looking at this project')
      }));
    });
    if (others.length) {
      peopleBox.appendChild(el('span', { 'class': 'aq-live', text: others.length === 1
        ? room.members[others[0]].name + ' is here' : others.length + ' others here' }));
    }
    shareButton.style.display = viewing || !room ? 'none' : '';
    var old = document.getElementById('aq-dash');
    if (old) { old.remove(); }
    if (me && me.role === 'teacher') {
      bar.appendChild(el('a', { id: 'aq-dash', href: '/teacher/', text: 'Teacher dashboard' }));
    }
    bar.style.display = (others.length || (room && !viewing) || (me && me.role === 'teacher')) ? '' : 'none';
  }

  function toast(text) {
    if (!toastBox) { return; }
    var t = el('div', { 'class': 'aq-toast', text: text });
    toastBox.appendChild(t);
    setTimeout(function () { t.remove(); }, 4500);
  }

  function showViewBanner(info) {
    if (banner) { banner.remove(); }
    banner = el('div', { id: 'aq-banner' }, [
      el('strong', { text: 'Read only. ' }),
      document.createTextNode('You are looking at “' + info.name + '” by ' + String(info.owner).replace(/\.$/, '') +
        '. Nothing you do here changes it.')
    ]);
    document.body.appendChild(banner);
  }

  // ---- share dialog ----

  function copyField(label, hint, path) {
    var url = location.origin + path;
    var input = el('input', { type: 'text', readonly: 'readonly', value: url, 'aria-label': label });
    var button = el('button', { type: 'button', 'class': 'aq-btn', text: 'Copy', onclick: function () {
      input.select();
      (navigator.clipboard ? navigator.clipboard.writeText(url) : Promise.reject())
        .catch(function () { document.execCommand('copy'); })
        .then(function () { button.textContent = 'Copied'; setTimeout(function () { button.textContent = 'Copy'; }, 1500); });
    } });
    return el('div', { 'class': 'aq-field' }, [
      el('div', { 'class': 'aq-label', text: label }),
      el('div', { 'class': 'aq-hint', text: hint }),
      el('div', { 'class': 'aq-row' }, [input, button])
    ]);
  }

  function openShareDialog() {
    var projectId = bridge.currentProjectId();
    if (!projectId || projectId === '0') { return; }
    var body = el('div', { 'class': 'aq-dialog-body', text: 'Loading…' });
    var overlay = el('div', { id: 'aq-overlay', onclick: function (e) { if (e.target === overlay) { close(); } } }, [
      el('div', { 'class': 'aq-dialog', role: 'dialog', 'aria-label': 'Share project' }, [
        el('div', { 'class': 'aq-dialog-head' }, [
          el('h2', { text: 'Share “' + bridge.currentProjectName() + '”' }),
          el('button', { type: 'button', 'class': 'aq-x', 'aria-label': 'Close', text: '×', onclick: close })
        ]),
        body
      ])
    ]);
    function close() { overlay.remove(); document.removeEventListener('keydown', onKey); }
    function onKey(e) { if (e.key === 'Escape') { close(); } }
    document.addEventListener('keydown', onKey);
    document.body.appendChild(overlay);

    function render(info) {
      body.textContent = '';
      if (info.level < 2) {
        body.appendChild(el('p', { text: 'You can look at this project but not share it.' }));
        return;
      }
      body.appendChild(copyField('Work together',
        'Anyone signed in to AppVenture who opens this link can edit the project with you, live.',
        info.editLink));
      body.appendChild(copyField('Show your work',
        'People who open this link can look at the project but cannot change it.',
        info.viewLink));

      var have = {};
      info.people.forEach(function (p) { have[p.user] = true; });
      var mates = info.classmates.filter(function (c) { return !have[c.user]; });
      if (mates.length) {
        var select = el('select', { 'aria-label': 'Classmate' }, mates.map(function (c) {
          return el('option', { value: c.user, text: c.name + '  (' + c.username + ')' });
        }));
        body.appendChild(el('div', { 'class': 'aq-field' }, [
          el('div', { 'class': 'aq-label', text: 'Add someone from your class' }),
          el('div', { 'class': 'aq-row' }, [select,
            el('button', { type: 'button', 'class': 'aq-btn aq-primary', text: 'Add as editor', onclick: function () {
              api('share/add', { project: Number(projectId), user: Number(select.value), level: 2 }).then(render).catch(fail);
            } })])
        ]));
      }

      var list = el('div', { 'class': 'aq-field' }, [el('div', { 'class': 'aq-label', text: 'Who has this project' })]);
      list.appendChild(el('div', { 'class': 'aq-person' }, [
        el('span', { text: info.owner }), el('span', { 'class': 'aq-role', text: 'Owner' })]));
      info.people.forEach(function (p) {
        list.appendChild(el('div', { 'class': 'aq-person' }, [
          el('span', { text: p.name }),
          el('span', { 'class': 'aq-role', text: p.level >= 2 ? 'Can edit' : 'Can view' }),
          el('button', { type: 'button', 'class': 'aq-btn', text: 'Remove', onclick: function () {
            api('share/remove', { project: Number(projectId), user: p.user }).then(render).catch(fail);
          } })
        ]));
      });
      body.appendChild(list);
      body.appendChild(el('button', { type: 'button', 'class': 'aq-link', text: 'Turn off the old links and make new ones',
        onclick: function () {
          if (confirm('The current links will stop working for anyone who has not opened them yet. Continue?')) {
            api('share/resetlinks', { project: Number(projectId) }).then(render).catch(fail);
          }
        } }));
    }
    function fail(e) { body.appendChild(el('p', { 'class': 'aq-error', text: e.message })); }
    api('share?project=' + projectId).then(render).catch(function (e) { body.textContent = e.message; });
  }

  // ------------------------------------------------------------------ helpers for the editors

  function workspaceFor(projectId, form) {
    var all = window.AQWorkspaces || [];
    for (var i = all.length - 1; i >= 0; i--) {
      if (all[i].formName === projectId + '_' + form && !all[i].disposed && all[i].rendered !== undefined) {
        return all[i];
      }
    }
    return null;
  }

  function formOf(workspace) {
    return String(workspace.formName).replace(/^[^_]*_/, '');
  }

  // Runs fn as "someone else's change": Blockly events it causes are tagged so
  // that we do not send them back out, and they stay off the local undo stack.
  function asRemote(workspace, fn) {
    var B = window.Blockly;
    var group = B.Events.getGroup();
    var undo = B.Events.getRecordUndo();
    var main = B.common.getMainWorkspace();
    remoteDepth++;
    B.Events.setGroup('aqr' + (++remoteCounter));
    B.Events.setRecordUndo(false);
    if (workspace) { B.common.setMainWorkspace(workspace); }
    try {
      return fn();
    } finally {
      if (workspace && main) { B.common.setMainWorkspace(main); }
      B.Events.setRecordUndo(undo);
      B.Events.setGroup(group || false);
      remoteDepth--;
    }
  }

  function isRemoteEvent(e) {
    return typeof e.group === 'string' && e.group.indexOf('aqr') === 0;
  }

  function applyBlocks(msg) {
    var workspace = workspaceFor(room.projectId, msg.form);
    if (!workspace || !workspace.loadComplete) { return; }
    var B = window.Blockly, event;
    try {
      event = B.Events.fromJson(msg.ev, workspace);
    } catch (x) { return; }
    var block = event.blockId ? workspace.getBlockById(event.blockId) : null;
    if (event.type === 'create' && block) { return; }                    // already have it
    if ((event.type === 'delete' || event.type === 'change' || event.type === 'move')
        && event.blockId && !block) { return; }                          // already gone
    try {
      asRemote(workspace, function () { event.run(true); });
    } catch (x) {
      if (window.console) { console.warn('AppVenture: could not apply a change from someone else', x); }
    }
  }

  function applyDesigner(msg) {
    var op = msg.op;
    try {
      asRemote(null, function () {
        bridge.applyDesignerOp(room.projectId, msg.form, op[0], op[1], op[2], op[3], op[4]);
      });
    } catch (x) {
      if (window.console) { console.warn('AppVenture: could not apply a Designer change', x); }
    }
  }

  function blocksXml(workspace) {
    try { return workspace.saveBlocksFile(false); } catch (x) { return null; }
  }

  // Replaces everything in a blocks workspace with the given saved blocks.
  function replaceBlocks(workspace, xml, formJson) {
    var B = window.Blockly;
    asRemote(workspace, function () {
      B.Events.disable();
      try { workspace.clear(); } finally { B.Events.enable(); }
      if (xml) { workspace.loadBlocksFile(formJson, xml).verifyAllBlocks(); }
      if (workspace.clearUndo) { workspace.clearUndo(); }
    });
  }

  // ------------------------------------------------------------------ the room

  function send(msg) {
    if (!room || !room.open) { return; }
    room.outbox.push(msg);
    if (!room.sendTimer && !room.sending) {
      room.sendTimer = setTimeout(flush, 50);
    }
  }

  function flush() {
    var r = room;
    if (!r) { return; }
    r.sendTimer = null;
    if (r.sending || !r.outbox.length) { return; }
    var msgs = r.outbox.splice(0, 200);
    r.sending = true;
    fetch('/aq/collab/send', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-AppQuest': '1' },
      body: JSON.stringify({ project: Number(r.projectId), client: clientId, msgs: msgs })
    }).then(function (res) {
      r.sending = false;
      if (r !== room) { return; }
      if (res.status === 403) { lostAccess(); return; }
      if (res.status === 410) { reconnect(); return; }
      if (r.outbox.length) { flush(); }
    }).catch(function () {
      r.sending = false;
      if (r === room) { r.outbox = msgs.concat(r.outbox); setTimeout(flush, 1500); }
    });
  }

  function lostAccess() {
    leaveRoom();
    alert('This project is no longer shared with you.');
    location.href = '/';
  }

  function leaveRoom() {
    if (!room) { return; }
    if (room.source) { room.source.close(); }
    clearTimeout(room.sendTimer);
    clearTimeout(room.syncTimer);
    room = null;
    renderBar();
  }

  function reconnect() {
    if (!room) { return; }
    var id = room.projectId, name = room.name, info = room.info;
    leaveRoom();
    joinRoom(id, name, info);
  }

  function joinRoom(projectId, name, info) {
    room = {
      projectId: projectId, name: name, info: info, members: {}, outbox: [],
      open: false, synced: false, queue: [], lastSeq: 0, canSend: !bridge.readOnly && info.level >= 2
    };
    var r = room;
    var source = r.source = new EventSource('/aq/collab/stream?project=' + projectId + '&client=' + clientId);
    source.onmessage = function (e) {
      if (r !== room) { return; }
      var msg;
      try { msg = JSON.parse(e.data); } catch (x) { return; }
      handle(msg);
    };
    source.onerror = function () {
      if (r !== room) { return; }
      r.open = false;
      if (!r.downSince) { r.downSince = Date.now(); }
      if (source.readyState === 2) {          // the browser gave up; try again ourselves
        setTimeout(function () { if (r === room) { reconnect(); } }, 3000);
      }
    };
  }

  function others(editorsOnly) {
    return Object.keys(room.members).filter(function (id) {
      return id !== clientId && (!editorsOnly || room.members[id].canEdit);
    }).map(function (id) { return room.members[id]; });
  }

  function handle(msg) {
    switch (msg.type) {
      case 'hello': onHello(msg); return;
      case 'join':
        room.members[msg.member.id] = msg.member;
        toast(msg.member.name + (msg.member.canEdit ? ' joined the project' : ' is looking at the project'));
        renderBar();
        return;
      case 'leave':
        delete room.members[msg.id];
        renderBar();
        return;
      case 'revoked': lostAccess(); return;
      case 'full': toast('This project already has the most people it can hold right now.'); return;
    }
    if (msg.seq) { room.lastSeq = msg.seq; }
    if (msg.type === 'sync-request') {
      if (msg.to === clientId) { answerSync(msg.from); }
      return;
    }
    if (msg.type === 'sync-state') {
      if (msg.to === clientId && !room.synced) { applySync(msg); }
      return;
    }
    if (!room.synced) { room.queue.push(msg); return; }
    apply(msg);
  }

  function apply(msg) {
    if (msg.type === 'blocks') { applyBlocks(msg); }
    else if (msg.type === 'designer') { applyDesigner(msg); }
    else if (msg.type === 'tree') {
      clearTimeout(room.treeTimer);
      var r = room;
      room.treeTimer = setTimeout(function () {
        if (r !== room) { return; }
        var before = bridge.formNames(r.projectId).length;
        bridge.refreshNodes(r.projectId);
        // A screen someone just made was loaded from the server; ask them for
        // anything they changed on it since.
        setTimeout(function () {
          if (r === room && bridge.formNames(r.projectId).length !== before) { requestSync(); }
        }, 2500);
      }, 400);
    }
  }

  function onHello(msg) {
    var r = room, wasDownFor = r.downSince ? Date.now() - r.downSince : 0;
    r.downSince = 0;
    r.open = true;
    r.members = {};
    msg.members.forEach(function (m) { r.members[m.id] = m; });
    renderBar();
    var returning = visited[r.projectId] === 'left';
    visited[r.projectId] = true;
    if (others(true).length) {
      requestSync();
    } else if ((returning || wasDownFor > 30000) && r.info.shared) {
      // Our copy may be out of date and there is nobody to ask: start again
      // from what is saved on the server.
      bridge.saveNow();
      setTimeout(function () { location.href = '/?aqopen=' + r.projectId; }, 1200);
    } else {
      r.synced = true;
    }
    if (r.outbox.length) { flush(); }
  }

  // Ask whoever has been in the project longest for its exact current state.
  function requestSync() {
    var r = room;
    var peers = others(true).sort(function (a, b) { return a.joined - b.joined; });
    if (!peers.length) { r.synced = true; drainQueue(null); return; }
    r.synced = false;
    r.syncFrom = peers[0].id;
    send({ type: 'sync-request', to: peers[0].id });
    clearTimeout(r.syncTimer);
    r.syncTimer = setTimeout(function () {
      if (r === room && !r.synced) { r.synced = true; drainQueue(null); }
    }, 8000);
  }

  function answerSync(to) {
    if (!room.canSend) { return; }
    var forms = {};
    bridge.formNames(room.projectId).forEach(function (form) {
      var workspace = workspaceFor(room.projectId, form);
      forms[form] = {
        scm: bridge.formJson(room.projectId, form),
        bky: workspace && workspace.loadComplete ? blocksXml(workspace) : null
      };
    });
    send({ type: 'sync-state', to: to, forms: forms, upTo: room.lastSeq });
    bridge.saveNow();
  }

  function applySync(msg) {
    var r = room, missing = false;
    clearTimeout(r.syncTimer);
    var mine = {};
    bridge.formNames(r.projectId).forEach(function (f) { mine[f] = true; });
    Object.keys(msg.forms).forEach(function (form) {
      var state = msg.forms[form];
      if (!mine[form]) { missing = true; return; }
      try {
        if (state.scm && bridge.formJson(r.projectId, form) !== state.scm) {
          asRemote(null, function () { bridge.reconcileForm(r.projectId, form, state.scm); });
        }
        var workspace = workspaceFor(r.projectId, form);
        if (workspace && workspace.loadComplete && state.bky !== null && blocksXml(workspace) !== state.bky) {
          replaceBlocks(workspace, state.bky, state.scm);
        }
      } catch (x) {
        if (window.console) { console.warn('AppVenture: could not sync ' + form, x); }
      }
    });
    r.synced = true;
    drainQueue(msg);
    if (missing) { apply({ type: 'tree' }); }
  }

  // Applies changes that arrived while we were waiting for the full state,
  // leaving out the ones that state already includes.
  function drainQueue(state) {
    var queue = room.queue;
    room.queue = [];
    queue.forEach(function (m) {
      if (state && (m.seq <= state.upTo || (m.from === state.from && m.seq < state.seq))) { return; }
      apply(m);
    });
  }

  // ------------------------------------------------------------------ called by the editor

  AQ.workspaceCreated = function (workspace) {
    workspace.addChangeListener(function (e) {
      if (!room || !room.canSend || !room.synced || remoteDepth > 0) { return; }
      if (String(workspace.projectId) !== room.projectId || !workspace.loadComplete) { return; }
      if (!e || e.isUiEvent || !BLOCK_EVENTS[e.type] || isRemoteEvent(e)) { return; }
      var json;
      try { json = e.toJson(); } catch (x) { return; }
      send({ type: 'blocks', form: formOf(workspace), ev: json });
    });
  };

  AQ.designerChanged = function (projectId, form, kind, uuid, a, b, index) {
    if (!room || !room.canSend || projectId !== room.projectId) { return; }
    send({ type: 'designer', form: form, op: [kind, uuid, a, b, index] });
  };

  AQ.treeChanged = function (projectId) {
    if (!room || !room.canSend || projectId !== room.projectId) { return; }
    clearTimeout(room.treeSendTimer);
    room.treeSendTimer = setTimeout(function () { send({ type: 'tree' }); }, 300);
  };

  AQ.projectOpened = function (projectId, name) {
    if (!bridge) { AQ.pendingProject = [projectId, name]; return; }
    if (room && room.projectId === projectId) { return; }
    if (room) { visited[room.projectId] = 'left'; }
    leaveRoom();
    api('project?project=' + projectId).then(function (info) {
      if (room) { return; }
      joinRoom(projectId, name, info);
      if (bridge.readOnly) { showViewBanner(info); }
      renderBar();
    }).catch(function () {});
  };

  AQ.bridgeReady = function () {
    bridge = window.AQBridge;
    (window.AQWorkspaces || []).forEach(function (w) {
      if (!w.aqAttached) { w.aqAttached = true; AQ.workspaceCreated(w); }
    });
    buildBar();
    api('me').then(function (who) { me = who; renderBar(); }).catch(function () {});
    if (AQ.pendingProject) {
      var p = AQ.pendingProject;
      AQ.pendingProject = null;
      AQ.projectOpened(p[0], p[1]);
    }
  };

  // Used by automated tests.
  AQ.debug = function () {
    return room ? { projectId: room.projectId, synced: room.synced, open: room.open,
      members: Object.keys(room.members).length, canSend: room.canSend } : null;
  };

  var css = document.createElement('style');
  css.textContent = [
    '#aq-bar{position:fixed;left:12px;bottom:14px;z-index:9000;display:flex;align-items:center;gap:8px;',
    'background:#fff;border-radius:16px;padding:7px 8px 7px 12px;',
    'box-shadow:0 5px 0 rgba(43,37,80,.28),0 8px 20px rgba(43,37,80,.2);font:800 14px Nunito,system-ui,sans-serif;color:#2b2550}',
    '#aq-people{display:flex;align-items:center;gap:4px}',
    '.aq-avatar{width:30px;height:30px;border-radius:10px;color:#fff;font-size:12px;font-weight:800;display:inline-flex;',
    'align-items:center;justify-content:center;border:2px solid #fff;margin-left:-6px;box-shadow:0 2px 0 rgba(43,37,80,.25)}',
    '.aq-avatar:first-child{margin-left:0}',
    '.aq-live{margin:0 4px 0 6px;color:#0c9c78;font-weight:800}',
    '#aq-share,.aq-btn{font:inherit;font-weight:800;border-radius:10px;border:0;background:#fff;',
    'color:#2b2550;padding:6px 16px;cursor:pointer;box-shadow:0 4px 0 #cfc6f3,inset 0 0 0 2px #cfc6f3;',
    'position:relative;top:0;margin-bottom:4px;transition:top .06s,box-shadow .06s,filter .12s}',
    '#aq-share,.aq-btn.aq-primary{background:#16c5c8;color:#fff;box-shadow:0 4px 0 #0e9da0}',
    '#aq-share:hover,.aq-btn:hover{filter:brightness(1.07)}',
    '#aq-share:active,.aq-btn.aq-primary:active{top:3px;box-shadow:0 1px 0 #0e9da0}',
    '.aq-btn:not(.aq-primary):active{top:3px;box-shadow:0 1px 0 #cfc6f3,inset 0 0 0 2px #cfc6f3}',
    '#aq-dash{color:#5a3fd0;text-decoration:none;padding:0 10px 0 4px}',
    '#aq-dash:hover{text-decoration:underline}',
    '#aq-toasts{position:fixed;left:12px;bottom:74px;z-index:9001;display:flex;flex-direction:column;gap:8px}',
    '.aq-toast{background:#2b2550;color:#fff;border-radius:12px;padding:9px 14px;font:700 14px Nunito,system-ui,sans-serif;',
    'box-shadow:0 4px 0 rgba(0,0,0,.3);max-width:320px}',
    '.ode-TopPanelWarningLabel{display:none!important}',
    '#aq-banner{position:fixed;bottom:0;left:50%;transform:translateX(-50%);z-index:9000;background:#ffc53d;',
    'border-radius:14px 14px 0 0;padding:8px 18px;box-shadow:0 -3px 0 #e39a00 inset;',
    'font:700 14px Nunito,system-ui,sans-serif;color:#2b2550;max-width:90vw}',
    '#aq-overlay{position:fixed;inset:0;z-index:9500;background:rgba(43,37,80,.55);display:flex;',
    'align-items:center;justify-content:center;padding:16px}',
    '.aq-dialog{background:#fff;border-radius:18px;width:100%;max-width:520px;max-height:90vh;overflow:auto;',
    'font:600 15px/1.5 Nunito,system-ui,sans-serif;color:#2b2550;box-shadow:0 7px 0 rgba(43,37,80,.35),0 16px 40px rgba(0,0,0,.3)}',
    '.aq-dialog-head{display:flex;align-items:center;padding:14px 20px;background:#7b5cff;color:#fff;border-radius:18px 18px 0 0}',
    '.aq-dialog-head h2{flex:1;margin:0;font:400 21px "Titan One",Nunito,sans-serif;overflow-wrap:anywhere}',
    '.aq-x{font-size:26px;line-height:1;border:0;background:none;cursor:pointer;color:#fff;padding:0 4px}',
    '.aq-dialog-body{padding:6px 20px 20px}',
    '.aq-field{margin-top:16px}.aq-label{font-weight:800}.aq-hint{color:#6a648f;font-size:14px;margin-bottom:6px}',
    '.aq-row{display:flex;gap:8px}',
    '#aq-overlay .aq-row input,#aq-overlay .aq-row select{flex:1;min-width:0;font:inherit;font-size:14px;font-weight:700;padding:7px 10px;border:3px solid #dcd5fa;border-radius:10px;color:inherit;background:#fff}',
    '.aq-person{display:flex;align-items:center;gap:10px;padding:7px 0;border-bottom:2px solid #eeeafc}',
    '.aq-person span:first-child{flex:1;overflow-wrap:anywhere}.aq-role{color:#6a648f;font-size:14px}',
    '.aq-link{margin-top:16px;border:0;background:none;color:#5a3fd0;font-weight:800;text-decoration:underline;cursor:pointer;font:inherit;padding:0}',
    '.aq-error{color:#c22a4c;font-weight:800}',
    '.aq-btn:focus-visible,#aq-share:focus-visible,.aq-x:focus-visible,.aq-link:focus-visible{outline:3px solid #ffc53d;outline-offset:2px}'
  ].join('');
  document.head.appendChild(css);

  // The editor theme goes at the end of <body> so that it comes after the
  // styles App Inventor injects while it starts up.
  var theme = document.createElement('link');
  theme.rel = 'stylesheet';
  theme.href = 'static/appquest/editor.css';
  (document.body || document.documentElement).appendChild(theme);
  var shellCss = document.createElement('link');
  shellCss.rel = 'stylesheet';
  shellCss.href = 'static/appquest/shell.css';
  (document.body || document.documentElement).appendChild(shellCss);
  var focusCss = document.createElement('link');
  focusCss.rel = 'stylesheet';
  focusCss.href = 'static/appquest/focus.css';
  (document.body || document.documentElement).appendChild(focusCss);
  var shellJs = document.createElement('script');
  shellJs.src = 'static/appquest/shell.js';
  document.head.appendChild(shellJs);


  if (window.AQBridge) { AQ.bridgeReady(); }
})();
