// AppVenture editor layout. Rearranges App Inventor's own controls into the
// AppVenture layout (see shell.css). Nothing here replaces editor behaviour:
// controls are only moved, labelled and shown or hidden, and everything is
// re-applied on a timer so it survives the editor redrawing itself.
(function () {
  'use strict';
  var root = document.documentElement;
  var AQ = window.AQCollab = window.AQCollab || {};

  var COMMON = ['Text', 'Title', 'Hint', 'Picture', 'Image', 'Icon', 'Source', 'BackgroundColor',
    'BackgroundImage', 'TextColor', 'FontSize', 'FontBold', 'TextAlignment', 'Shape', 'Width',
    'Height', 'AlignHorizontal', 'AlignVertical', 'Visible', 'Enabled', 'Checked', 'On',
    'ElementsFromString', 'Selection', 'Prompt', 'MinValue', 'MaxValue', 'ThumbPosition',
    'PaintColor', 'LineWidth', 'Radius', 'Speed', 'Heading', 'Interval', 'X', 'Y', 'Message',
    'HomeUrl', 'AppName', 'Scrollable', 'TimerInterval', 'TimerEnabled', 'Volume', 'Loop',
    'Language', 'Pitch', 'Url', 'Columns', 'Rows', 'ColorLeft', 'ColorRight', 'ThumbColorActive'];
  var HUES = {
    teal: ['TextBox', 'PasswordTextBox', 'EmailPicker', 'CheckBox', 'Switch', 'ListPicker',
      'Spinner', 'DatePicker', 'TimePicker', 'ListView', 'ContactPicker', 'PhoneNumberPicker',
      'ImagePicker', 'FilePicker', 'HorizontalArrangement', 'HorizontalScrollArrangement'],
    amber: ['Image', 'Camera', 'Camcorder', 'Player', 'Sound', 'SoundRecorder', 'VideoPlayer',
      'SpeechRecognizer', 'TextToSpeech', 'Translator', 'WebViewer', 'Canvas', 'Map',
      'TableArrangement', 'ImageBot', 'ChatBot'],
    pink: ['Slider', 'CircularProgress', 'LinearProgress', 'Notifier', 'Ball',
      'VerticalArrangement', 'VerticalScrollArrangement'],
    violet: ['Button', 'Label', 'ImageSprite', 'TabArrangement']
  };
  var CYCLE = ['violet', 'teal', 'amber', 'pink'];
  var hueOf = {};
  Object.keys(HUES).forEach(function (h) { HUES[h].forEach(function (n) { hueOf[n] = h; }); });

  function q(sel, base) { return (base || document).querySelector(sel); }
  function qa(sel, base) { return Array.prototype.slice.call((base || document).querySelectorAll(sel)); }
  function make(tag, attrs, text) {
    var e = document.createElement(tag);
    Object.keys(attrs || {}).forEach(function (k) { e.setAttribute(k, attrs[k]); });
    if (text) { e.textContent = text; }
    return e;
  }
  function view() {
    try { return (window.AQBridge && window.AQBridge.view && window.AQBridge.view()) || 'other'; }
    catch (e) { return 'other'; }
  }
  function inEditor(v) { return v === 'design' || v === 'code'; }

  // ---- header -----------------------------------------------------------
  function header() {
    var step = q('.aq-step');
    var bar = step && step.closest('.ya-Toolbar');
    if (!bar) { return null; }
    bar.classList.add('aq-header');
    return bar;
  }

  function setUpHeader(v) {
    var bar = header();
    if (!bar) { return; }
    var center = q(':scope > .center', bar), right = q(':scope > .right', bar);
    // step 3: the Connect menu
    if (center && !q('.aq-step-test', center)) {
      var connect = qa('.ode-TopToolbar .left > .ode-TopPanelButton')[1];
      if (connect) {
        connect.classList.add('aq-step', 'aq-step-test');
        center.appendChild(connect);
      }
    }
    if (right && !document.getElementById('aq-menu-btn')) {
      var b = make('button', { id: 'aq-menu-btn', type: 'button', title: 'Menu',
        'aria-label': 'Menu: projects, build, settings, help, sign out' }, 'menu');
      b.addEventListener('click', function (ev) {
        ev.stopPropagation();
        root.classList.toggle('aq-menu-open');
      });
      right.appendChild(b);
    }
    // people + Share live in the header while a project is open
    var people = document.getElementById('aq-bar');
    if (people && right) {
      var want = inEditor(v) ? right : document.body;
      if (people.parentNode !== want) { want.insertBefore(people, want === right ? right.firstChild : null); }
    }
    // teacher dashboard link in the pop-out menu
    var top = q('.ode-TopPanel');
    var dash = document.getElementById('aq-dash');
    var link = q('.aq-menu-link');
    if (top && dash && !link) {
      top.appendChild(make('a', { 'class': 'aq-menu-link', href: '/teacher/' }, 'Teacher dashboard'));
    } else if (link && !dash) { link.remove(); }
  }

  document.addEventListener('click', function (ev) {
    if (!root.classList.contains('aq-menu-open')) { return; }
    var t = ev.target;
    if (t.closest && (t.closest('#aq-menu-btn') || t.closest('.ode-TopPanel'))) { return; }
    root.classList.remove('aq-menu-open');
  }, true);
  document.addEventListener('keydown', function (ev) {
    if (ev.key === 'Escape') { root.classList.remove('aq-menu-open'); }
  });

  // ---- light / dark -------------------------------------------------------
  function setUpTheme() {
    var dark = false;
    try { dark = !!(window.AQBridge && window.AQBridge.dark && window.AQBridge.dark()); } catch (e) { /* not ready */ }
    root.classList.toggle('aq-dark', dark);
    var group = q('.ode-TopPanel .ode-TopToolbar > .left');
    if (!group || !window.AQBridge || !window.AQBridge.setDark) { return; }
    var b = q('.aq-theme-btn');
    if (!b) {
      b = make('div', { 'class': 'ode-TopPanelButton aq-theme-btn', role: 'button', tabindex: '0' });
      var flip = function () { window.AQBridge.setDark(!root.classList.contains('aq-dark')); };
      b.addEventListener('click', flip);
      b.addEventListener('keydown', function (ev) {
        if (ev.key === 'Enter' || ev.key === ' ') { ev.preventDefault(); flip(); }
      });
      group.appendChild(b);
    }
    var label = dark ? 'Light mode' : 'Dark mode';
    if (b.textContent !== label) { b.textContent = label; }
  }

  // ---- right-hand tabs --------------------------------------------------
  var TABS = [['props', 'Change it'], ['parts', 'Parts'], ['files', 'Files']];
  function setTab(name) {
    root.setAttribute('data-aq-tab', name);
    qa('#aq-tabs button').forEach(function (b) {
      b.setAttribute('aria-selected', String(b.getAttribute('data-tab') === name));
    });
  }
  function setUpTabs() {
    var cols = q('.ode-WorkColumns');
    if (!cols) { return; }
    // the editor reorders its columns between Design and Code, so name them
    var sides = qa(':scope > .ode-Designer-RightColumns', cols);
    var withProps = sides.filter(function (c) { return !!q('.ode-PropertiesPanelOuter', c); });
    if (sides.length === 2 && withProps.length === 1 && !q(':scope > .aq-col-props', cols)) {
      sides.forEach(function (c) {
        c.classList.add(c === withProps[0] ? 'aq-col-props' : 'aq-col-tree');
      });
    }
    if (!document.getElementById('aq-tabs')) {
      var strip = make('div', { id: 'aq-tabs', role: 'tablist' });
      TABS.forEach(function (t) {
        var b = make('button', { type: 'button', role: 'tab', 'data-tab': t[0] }, t[1]);
        b.addEventListener('click', function () { setTab(t[0]); });
        strip.appendChild(b);
      });
      cols.appendChild(strip);   // last, so the editor's own columns keep their order
      setTab(root.getAttribute('data-aq-tab') || 'props');
      var viewer = q('.ViewerBox', cols);
      if (viewer) {
        viewer.addEventListener('mousedown', function () {
          if (root.getAttribute('data-aq-view') === 'design') { setTab('props'); }
        }, true);
      }
    }
  }

  // ---- parts rail and drawer ---------------------------------------------
  function openCategory(cat) {
    qa('.ode-PaletteCategory').forEach(function (c) { c.classList.toggle('aq-open', c === cat); });
  }
  function setUpPalette() {
    var cats = qa('.ode-PaletteCategory');
    if (!cats.length) { return; }
    cats.forEach(function (cat) {
      var head = q('.ode-PaletteCategoryHeader', cat);
      if (!head) { return; }
      if (!cat.hasAttribute('data-aq-cat')) {
        var t = q('.ode-PaletteCategoryText', cat);
        cat.setAttribute('data-aq-cat', t ? t.textContent.trim() : '');
        head.addEventListener('click', function () { openCategory(cat); });
        head.addEventListener('keydown', function (ev) {
          if (ev.key === 'Enter' || ev.key === ' ') { openCategory(cat); }
        });
      }
    });
    qa('.ode-Designer-LeftColumn .ode-SimplePaletteItem:not([data-aq-hue])').forEach(function (item) {
      var cap = q('.ode-SimplePaletteItem-caption', item);
      var name = cap ? cap.textContent.trim() : '';
      var wrap = item.parentNode, i = Array.prototype.indexOf.call(wrap.parentNode.children, wrap);
      item.setAttribute('data-aq-hue', hueOf[name] || CYCLE[Math.max(i, 0) % CYCLE.length]);
    });
    if (!q('.ode-PaletteCategory.aq-open')) {
      var first = cats.filter(function (c) { return c.offsetParent !== null || c.firstElementChild; })[0];
      if (first) { openCategory(first); }
    }
  }

  // ---- settings: the common ones first -----------------------------------
  function setUpProps(v) {
    if (v !== 'design') { return; }
    var panel = qa('.ode-PropertiesPanel').filter(function (p) { return p.offsetParent !== null; })[0];
    var column = q('.ode-WorkColumns > .aq-col-props');
    if (!column) { return; }
    if (panel) {
      var rows = qa('.ode-PropertyRow', panel), any = false;
      var rare = rows.map(function (row) {
        var label = q('.ode-PropertyLabel', row);
        var m = label && /^prop-label-([A-Za-z0-9_]+?)-/.exec(label.id || '');
        var common = !!m && COMMON.indexOf(m[1]) >= 0;
        any = any || common;
        return !common;
      });
      // a part with none of the usual settings shows everything it has
      rows.forEach(function (row, i) { row.classList.toggle('aq-rare', any && rare[i]); });
      qa('.ode-PropertyCategory', panel).forEach(function (c) {
        c.classList.toggle('aq-empty', !q('.ode-PropertyRow:not(.aq-rare)', c));
      });
    }
    if (!column.aqWatched) {
      column.aqWatched = true;
      var queued = false;
      new MutationObserver(function () {
        if (queued) { return; }
        queued = true;
        requestAnimationFrame(function () { queued = false; setUpProps(view()); });
      }).observe(column, { childList: true, subtree: true });
    }
    var extra = document.getElementById('aq-props-extra');
    if (!extra) {
      extra = make('div', { id: 'aq-props-extra' });
      var doBox = make('div', { 'class': 'aq-do' }, 'Make it do something');
      var go = make('button', { type: 'button' }, 'Add code for this part');
      go.addEventListener('click', function () {
        try {
          var name = window.AQBridge.selectedComponent();
          if (name) { window.AQBridge.showBlocksFor(name); }
        } catch (e) { /* the editor is not ready */ }
      });
      doBox.appendChild(go);
      var all = make('button', { type: 'button', 'class': 'aq-all', 'aria-pressed': 'false' }, 'All settings');
      all.addEventListener('click', function () {
        var on = root.classList.toggle('aq-all-props');
        all.textContent = on ? 'Fewer settings' : 'All settings';
        all.setAttribute('aria-pressed', String(on));
      });
      extra.appendChild(doBox);
      extra.appendChild(all);
    }
    if (extra.parentNode !== column || column.lastElementChild !== extra) { column.appendChild(extra); }
  }

  // ---- my projects: "Shared with me" ---------------------------------------
  var shared = null, sharedKey = '', sharedAt = 0;
  function when(ms) {
    var mins = Math.round((Date.now() - ms) / 60000);
    if (mins < 2) { return 'just now'; }
    if (mins < 60) { return mins + ' minutes ago'; }
    if (mins < 60 * 36) { return Math.round(mins / 60) + ' hours ago'; }
    return Math.round(mins / 1440) + ' days ago';
  }
  function loadShared() {
    if (Date.now() - sharedAt < 15000) { return; }
    sharedAt = Date.now();
    fetch('/aq/api/shared', { credentials: 'same-origin' })
      .then(function (res) { return res.ok ? res.json() : null; })
      .then(function (list) { if (list) { shared = list; drawShared(); } })
      .catch(function () { /* try again on the next tick */ });
  }
  function drawShared() {
    var box = q('.ode-Box-projectlist');
    if (!box || !shared) { return; }
    // projects other people own are shown in their own section, not among mine
    var ids = {};
    shared.forEach(function (p) { ids[p.id] = true; });
    qa('[data-aq-pid]', box).forEach(function (row) {
      row.classList.toggle('aq-shared-row', !!ids[row.getAttribute('data-aq-pid')]);
    });
    var key = JSON.stringify(shared);
    var section = document.getElementById('aq-shared');
    if (section && key === sharedKey && section.parentNode === box) { return; }
    if (section && q('.aq-confirm', section) && shared.length) { return; }
    sharedKey = key;
    if (section) { section.remove(); }
    if (!shared.length) { return; }
    section = make('section', { id: 'aq-shared', 'aria-label': 'Shared with me' });
    section.appendChild(make('h2', {}, 'Shared with me'));
    var grid = make('div', { 'class': 'aq-shared-grid' });
    shared.forEach(function (p) {
      var card = make('a', { 'class': 'aq-shared-card',
        href: (p.canEdit ? '/?aqopen=' : '/?aqview=') + p.id });
      card.appendChild(make('span', { 'class': 'aq-thumb' }));
      card.appendChild(make('span', { 'class': 'aq-name' }, p.name));
      card.appendChild(make('span', { 'class': 'aq-by' }, 'By ' + p.owner + ' \u00b7 edited ' + when(p.modified)));
      var here = p.here || [];
      if (here.length) {
        card.appendChild(make('span', { 'class': 'aq-here' }, here.length === 1
          ? here[0] + ' is in it now'
          : here.length === 2 ? here[0] + ' and ' + here[1] + ' are in it now'
            : here[0] + ' and ' + (here.length - 1) + ' others are in it now'));
      }
      var foot = make('span', { 'class': 'aq-foot' });
      foot.appendChild(make('span', { 'class': 'aq-open' },
        p.canEdit ? (here.length ? 'Join' : 'Open') : 'Look'));
      foot.appendChild(make('span', { 'class': 'aq-badge' + (p.canEdit ? ' aq-edit' : '') },
        p.canEdit ? 'Can edit' : 'View only'));
      card.appendChild(foot);
      var wrap = make('div', { 'class': 'aq-shared-wrap' });
      var remove = make('button', { type: 'button', 'class': 'aq-remove', title: 'Remove from my list',
        'aria-label': 'Remove ' + p.name + ' from my list' }, 'close');
      remove.addEventListener('click', function () { confirmRemove(p, wrap, remove); });
      wrap.appendChild(card);
      wrap.appendChild(remove);
      grid.appendChild(wrap);
    });
    section.appendChild(grid);
    box.appendChild(section);
  }
  // Removing only takes the project off this person's page; the owner keeps
  // it and can share it again.
  function confirmRemove(p, wrap, button) {
    if (q('.aq-confirm', wrap)) { return; }
    var box = make('div', { 'class': 'aq-confirm', role: 'alertdialog',
      'aria-label': 'Remove ' + p.name + ' from my list?' });
    box.appendChild(make('p', {}, 'Remove "' + p.name + '" from your list? ' + p.owner +
      ' keeps the project and can share it with you again.'));
    var yes = make('button', { type: 'button', 'class': 'aq-yes' }, 'Remove');
    var no = make('button', { type: 'button', 'class': 'aq-no' }, 'Keep');
    no.addEventListener('click', function () { box.remove(); button.focus(); });
    yes.addEventListener('click', function () {
      yes.disabled = true;
      fetch('/aq/api/share/remove', { method: 'POST', credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json', 'X-AppQuest': '1' },
        body: JSON.stringify({ project: p.id, user: 0 }) })
        .then(function (res) {
          if (!res.ok) { throw new Error('failed'); }
          shared = shared.filter(function (x) { return x.id !== p.id; });
          drawShared();
        })
        .catch(function () {
          yes.disabled = false;
          q('p', box).textContent = 'That did not work. Check your connection and try again.';
        });
    });
    box.appendChild(no);
    box.appendChild(yes);
    wrap.appendChild(box);
    no.focus();
  }
  function setUpShared(v) {
    if (v !== 'projects') { return; }
    loadShared();
    drawShared();
  }

  // ---- keep it applied -----------------------------------------------------
  function apply() {
    var v = view();
    if (root.getAttribute('data-aq-view') !== v) {
      root.setAttribute('data-aq-view', v);
      root.classList.remove('aq-menu-open');
      sharedAt = 0;   // refresh "Shared with me" whenever the project list is shown
      // let the blocks workspace and the phone measure the new layout
      setTimeout(function () { window.dispatchEvent(new Event('resize')); }, 60);
    }
    try { setUpTheme(); setUpHeader(v); setUpTabs(); setUpPalette(); setUpProps(v); setUpShared(v); }
    catch (e) { if (window.console) { console.warn('AppVenture layout', e); } }
  }
  AQ.viewChanged = function () { setTimeout(apply, 0); setTimeout(apply, 250); };
  setInterval(apply, 1000);
  apply();
})();
