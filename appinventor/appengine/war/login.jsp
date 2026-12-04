<%@page contentType="text/html" pageEncoding="UTF-8" session="false" %>
<%@page import="org.apache.commons.lang3.StringEscapeUtils"%>
<%-- AppVenture sign-in page. The forms talk to AqServlet (/aq/auth/...). --%>
<%
   String error = StringEscapeUtils.escapeHtml4(request.getParameter("error"));
%>
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta http-equiv="Cache-Control" content="no-cache, must-revalidate">
  <title>Sign in · AppVenture</title>
  <link rel="icon" href="/static/appquest/logo.svg">
  <link rel="stylesheet" href="/static/appquest/aq.css">
</head>
<body>
<main class="signin">
  <span class="brand"><img src="/static/appquest/logo.svg" alt="">AppVenture</span>
  <p class="tagline">Build real phone apps, together.</p>

  <div class="card">
    <div class="tabs" role="tablist">
      <button type="button" role="tab" id="tab-student" aria-selected="true">Student</button>
      <button type="button" role="tab" id="tab-teacher" aria-selected="false">Teacher</button>
    </div>

    <form id="student-form" autocomplete="off">
      <label for="classCode">Class code</label>
      <input type="text" id="classCode" maxlength="12" autocapitalize="characters"
             spellcheck="false" required>
      <label for="username">Username</label>
      <input type="text" id="username" maxlength="40" autocapitalize="none"
             spellcheck="false" required>
      <label for="pin">PIN</label>
      <input type="password" id="pin" inputmode="numeric" maxlength="40" required>
      <button class="btn primary" type="submit">Sign in</button>
      <p class="switch muted">Your teacher gives you these three things.</p>
    </form>

    <form id="teacher-form" class="hidden">
      <label for="email">Email</label>
      <input type="email" id="email" autocomplete="username" required>
      <label for="password">Password</label>
      <input type="password" id="password" autocomplete="current-password" required>
      <button class="btn primary" type="submit">Sign in</button>
      <p class="switch" id="signup-offer">New here?
        <button type="button" id="show-signup">Create a teacher account</button></p>
    </form>

    <form id="signup-form" class="hidden">
      <label for="su-name">Your name (students see this)</label>
      <input type="text" id="su-name" maxlength="80" autocomplete="name" required>
      <label for="su-email">Email</label>
      <input type="email" id="su-email" autocomplete="username" required>
      <label for="su-password">Password (8 or more characters)</label>
      <input type="password" id="su-password" minlength="8" autocomplete="new-password" required>
      <div id="su-code-row" class="hidden">
        <label for="su-code">Sign-up code</label>
        <input type="text" id="su-code" autocomplete="off">
      </div>
      <button class="btn primary" type="submit">Create account</button>
      <p class="switch">Already have one?
        <button type="button" id="show-signin">Sign in</button></p>
    </form>

    <div class="error<%= error == null ? " hidden" : "" %>" id="error" role="alert"><%= error == null ? "" : error %></div>
  </div>

  <footer>AppVenture is built on <a href="https://appinventor.mit.edu" target="_blank"
    rel="noopener">MIT App Inventor</a>, open source under the Apache 2.0 license.</footer>
</main>
<script>
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var params = new URLSearchParams(location.search);
  var forms = { student: $('student-form'), teacher: $('teacher-form'), signup: $('signup-form') };

  function show(which) {
    Object.keys(forms).forEach(function (k) { forms[k].classList.toggle('hidden', k !== which); });
    $('tab-student').setAttribute('aria-selected', which === 'student');
    $('tab-teacher').setAttribute('aria-selected', which !== 'student');
    $('error').classList.add('hidden');
    var first = forms[which].querySelector('input:not([value]), input');
    try { localStorage.setItem('aq.tab', which === 'student' ? 'student' : 'teacher'); } catch (e) {}
    if (first) { first.focus(); }
  }

  // Only ever go back to a page on this site after signing in.
  function destination(role) {
    var r = params.get('redirect');
    if (r && /^\/(?!\/)[\w\-\/?=&.]*$/.test(r)) { return r; }
    return role === 'teacher' ? '/teacher/' : '/';
  }

  function post(path, body, role, form) {
    var button = form.querySelector('button[type=submit]');
    button.disabled = true;
    $('error').classList.add('hidden');
    fetch(path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-AppQuest': '1' },
      body: JSON.stringify(body)
    }).then(function (res) {
      return res.json().then(function (data) { return { ok: res.ok, data: data }; });
    }).then(function (r) {
      if (r.ok) { location.href = destination(role); return; }
      throw new Error(r.data.error || 'Could not sign in.');
    }).catch(function (e) {
      $('error').textContent = e.message || 'Could not reach AppVenture. Check your connection.';
      $('error').classList.remove('hidden');
      button.disabled = false;
    });
  }

  $('tab-student').onclick = function () { show('student'); };
  $('tab-teacher').onclick = function () { show('teacher'); };
  $('show-signup').onclick = function () { show('signup'); };
  $('show-signin').onclick = function () { show('teacher'); };

  forms.student.onsubmit = function (e) {
    e.preventDefault();
    var code = $('classCode').value.trim().toUpperCase();
    var username = $('username').value.trim().toLowerCase();
    try { localStorage.setItem('aq.class', code); localStorage.setItem('aq.user', username); } catch (x) {}
    post('/aq/auth/student', { classCode: code, username: username, pin: $('pin').value }, 'student', forms.student);
  };
  forms.teacher.onsubmit = function (e) {
    e.preventDefault();
    post('/aq/auth/teacher', { email: $('email').value.trim(), password: $('password').value }, 'teacher', forms.teacher);
  };
  forms.signup.onsubmit = function (e) {
    e.preventDefault();
    post('/aq/auth/signup', { name: $('su-name').value.trim(), email: $('su-email').value.trim(),
      password: $('su-password').value, code: $('su-code').value.trim() }, 'teacher', forms.signup);
  };

  fetch('/aq/config').then(function (r) { return r.json(); }).then(function (c) {
    if (c.signup === 'closed') { $('signup-offer').classList.add('hidden'); }
    if (c.signup === 'code') { $('su-code-row').classList.remove('hidden'); $('su-code').required = true; }
  }).catch(function () {});

  var saved = {};
  try { saved = { tab: localStorage.getItem('aq.tab'), cls: localStorage.getItem('aq.class'), user: localStorage.getItem('aq.user') }; } catch (e) {}
  var cls = params.get('class') || saved.cls;
  if (cls) { $('classCode').value = cls.toUpperCase(); }
  if (saved.user && !params.get('class')) { $('username').value = saved.user; }
  show(params.get('class') ? 'student' : (saved.tab === 'teacher' ? 'teacher' : 'student'));
  if (cls && !$('username').value) { $('username').focus(); }
  else if (cls && $('username').value) { $('pin').focus(); }
})();
</script>
</body>
</html>
