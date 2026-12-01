(function () {
  'use strict';

  var TASK_STATUSES = ['PENDING', 'IN_PROGRESS', 'UNDER_REVIEW', 'COMPLETED'];
  var state = {
    adminTasks: [],
    adminUsers: [],
    adminClients: []
  };

  function getCsrfHeaders() {
    var tokenMeta = document.querySelector('meta[name="_csrf"]');
    var headerMeta = document.querySelector('meta[name="_csrf_header"]');
    var headers = {};
    if (tokenMeta && headerMeta) {
      headers[headerMeta.getAttribute('content')] = tokenMeta.getAttribute('content');
    }
    return headers;
  }

  function showBanner(message, type) {
    var banner = document.getElementById('portalAlertBanner');
    var textEl = document.getElementById('portalAlertText');
    if (!banner || !textEl) {
      return;
    }
    banner.classList.remove('portal-alert--error', 'portal-alert--success');
    banner.classList.add(type === 'error' ? 'portal-alert--error' : 'portal-alert--success');
    textEl.textContent = message || '';
    banner.hidden = false;
  }

  function hideBanner() {
    var banner = document.getElementById('portalAlertBanner');
    if (banner) {
      banner.hidden = true;
    }
  }

  function clearNode(node) {
    while (node.firstChild) {
      node.removeChild(node.firstChild);
    }
  }

  function el(tag, className, text) {
    var node = document.createElement(tag);
    if (className) {
      node.className = className;
    }
    if (text !== undefined && text !== null) {
      node.textContent = String(text);
    }
    return node;
  }

  async function portalFetchJson(url, options) {
    var opts = Object.assign({ credentials: 'same-origin' }, options || {});
    opts.headers = Object.assign(
      { 'Accept': 'application/json' },
      getCsrfHeaders(),
      opts.headers || {}
    );
    var response = await fetch(url, opts);
    var rawText = await response.text();
    var payload = null;
    if (rawText) {
      try {
        payload = JSON.parse(rawText);
      } catch (_ignored) {
        payload = null;
      }
    }
    if (!response.ok) {
      var message = (payload && payload.error) ? payload.error : ('Request failed: HTTP ' + response.status);
      var error = new Error(message);
      error.status = response.status;
      error.payload = payload;
      throw error;
    }
    return payload;
  }

  function renderDiagnosticResult(targetEl, data) {
    if (!targetEl) {
      return;
    }
    clearNode(targetEl);
    var pre = el('pre', 'portal-pre', JSON.stringify(data, null, 2));
    targetEl.appendChild(pre);
  }

  function buildEmptyState(text) {
    return el('div', 'portal-empty', text);
  }

  function buildBadge(text, variant) {
    var cls = 'portal-badge';
    if (variant) {
      cls += ' portal-badge--' + variant;
    }
    return el('span', cls, text);
  }

  function buildStatusSelect(currentStatus, onChange) {
    var select = el('select', 'form-control');
    select.setAttribute('aria-label', 'Task workflow status');
    TASK_STATUSES.forEach(function (statusValue) {
      var option = el('option', null, statusValue);
      option.value = statusValue;
      if (statusValue === currentStatus) {
        option.selected = true;
      }
      select.appendChild(option);
    });
    select.addEventListener('change', function () {
      onChange(select.value);
    });
    return select;
  }

  function renderEmployeeOpenPool(tasks) {
    var container = document.getElementById('openPoolContainer');
    if (!container) {
      return;
    }
    clearNode(container);
    if (!Array.isArray(tasks) || tasks.length === 0) {
      container.appendChild(buildEmptyState('No unassigned tasks are currently in the open pool.'));
      return;
    }

    var table = el('table', 'portal-table');
    var thead = el('thead');
    var headRow = el('tr');
    ['Deadline', 'Client', 'Task', 'Status', 'Action'].forEach(function (heading) {
      headRow.appendChild(el('th', null, heading));
    });
    thead.appendChild(headRow);
    table.appendChild(thead);

    var tbody = el('tbody');
    tasks.forEach(function (task) {
      var tr = el('tr', 'open-pool-row');
      tr.appendChild(el('td', null, task.deadline || '—'));
      tr.appendChild(el('td', null, task.clientName || '—'));

      var titleTd = el('td');
      titleTd.appendChild(el('strong', null, task.title || 'Untitled'));
      if (task.description) {
        titleTd.appendChild(el('div', 'portal-muted', task.description));
      }
      tr.appendChild(titleTd);

      var statusTd = el('td');
      statusTd.appendChild(buildBadge(task.status || 'PENDING', 'open'));
      tr.appendChild(statusTd);

      var actionTd = el('td');
      var claimBtn = el('button', 'btn btn-primary btn-sm', 'Take this task');
      claimBtn.type = 'button';
      claimBtn.setAttribute('data-claim-task-id', String(task.id));
      claimBtn.addEventListener('click', function () {
        handleClaimTask(task.id, claimBtn);
      });
      actionTd.appendChild(claimBtn);
      tr.appendChild(actionTd);

      tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    container.appendChild(table);
  }

  function renderEmployeeMyTasks(tasks) {
    var container = document.getElementById('myTasksContainer');
    if (!container) {
      return;
    }
    clearNode(container);
    if (!Array.isArray(tasks) || tasks.length === 0) {
      container.appendChild(buildEmptyState('You have no assigned tasks right now. Claim a task from the Open Work Pool above.'));
      return;
    }

    var table = el('table', 'portal-table');
    var thead = el('thead');
    var headRow = el('tr');
    ['Deadline', 'Client', 'Task', 'Status', 'Actions'].forEach(function (heading) {
      headRow.appendChild(el('th', null, heading));
    });
    thead.appendChild(headRow);
    table.appendChild(thead);

    var tbody = el('tbody');
    tasks.forEach(function (task) {
      var tr = el('tr');
      tr.appendChild(el('td', null, task.deadline || '—'));
      tr.appendChild(el('td', null, task.clientName || '—'));

      var titleTd = el('td');
      titleTd.appendChild(el('strong', null, task.title || 'Untitled'));
      if (task.description) {
        titleTd.appendChild(el('div', 'portal-muted', task.description));
      }
      tr.appendChild(titleTd);

      var statusTd = el('td');
      var select = buildStatusSelect(task.status, function (nextStatus) {
        handleEmployeeStatusChange(task.id, nextStatus);
      });
      statusTd.appendChild(select);
      tr.appendChild(statusTd);

      var actionTd = el('td');
      if (task.status === 'PENDING') {
        var releaseBtn = el('button', 'btn btn-secondary btn-sm', 'Return to pool');
        releaseBtn.type = 'button';
        releaseBtn.setAttribute('data-release-task-id', String(task.id));
        releaseBtn.addEventListener('click', function () {
          handleReleaseTask(task.id, releaseBtn);
        });
        actionTd.appendChild(releaseBtn);
      } else {
        actionTd.appendChild(el('span', 'portal-muted', 'In workflow'));
      }
      tr.appendChild(actionTd);

      tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    container.appendChild(table);
  }

  async function refreshEmployeeWorkspace() {
    var openContainer = document.getElementById('openPoolContainer');
    var myContainer = document.getElementById('myTasksContainer');
    if (!openContainer || !myContainer) {
      return;
    }
    try {
      var results = await Promise.all([
        portalFetchJson('/api/portal/tasks/open'),
        portalFetchJson('/api/portal/tasks')
      ]);
      renderEmployeeOpenPool(results[0]);
      renderEmployeeMyTasks(results[1]);
    } catch (err) {
      showBanner(err.message, 'error');
    }
  }

  async function handleClaimTask(taskId, button) {
    hideBanner();
    button.disabled = true;
    try {
      var claimed = await portalFetchJson('/api/portal/tasks/' + encodeURIComponent(taskId) + '/claim', {
        method: 'POST'
      });
      showBanner('Claimed "' + (claimed.title || ('Task #' + taskId)) + '" into your queue.', 'success');
    } catch (err) {
      showBanner(err.message, 'error');
    } finally {
      button.disabled = false;
      await refreshEmployeeWorkspace();
    }
  }

  async function handleReleaseTask(taskId, button) {
    hideBanner();
    button.disabled = true;
    try {
      var released = await portalFetchJson('/api/portal/tasks/' + encodeURIComponent(taskId) + '/release', {
        method: 'POST'
      });
      showBanner('Returned "' + (released.title || ('Task #' + taskId)) + '" to the open pool.', 'success');
    } catch (err) {
      showBanner(err.message, 'error');
    } finally {
      button.disabled = false;
      await refreshEmployeeWorkspace();
    }
  }

  async function handleEmployeeStatusChange(taskId, nextStatus) {
    hideBanner();
    try {
      await portalFetchJson('/api/portal/tasks/' + encodeURIComponent(taskId) + '/status', {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ status: nextStatus })
      });
      showBanner('Updated task #' + taskId + ' to ' + nextStatus + '.', 'success');
    } catch (err) {
      showBanner(err.message, 'error');
    } finally {
      await refreshEmployeeWorkspace();
    }
  }

  function populateClientSelect(clients) {
    var select = document.getElementById('createTaskClientId');
    if (!select) {
      return;
    }
    var currentVal = select.value;
    clearNode(select);
    select.appendChild(el('option', null, 'Select client...'));
    clients.forEach(function (client) {
      var option = el('option', null, client.name + (client.officeHub ? ' (' + client.officeHub + ')' : ''));
      option.value = String(client.id);
      if (String(client.id) === currentVal) {
        option.selected = true;
      }
      select.appendChild(option);
    });
  }

  function buildAssigneeOptions(selectEl, selectedUserId, currentAssignedName) {
    clearNode(selectEl);
    var poolOption = el('option', null, 'Leave in open pool');
    poolOption.value = '';
    if (selectedUserId === null || selectedUserId === undefined || selectedUserId === '') {
      poolOption.selected = true;
    }
    selectEl.appendChild(poolOption);

    var foundSelected = (selectedUserId === null || selectedUserId === undefined || selectedUserId === '');
    state.adminUsers.forEach(function (user) {
      if (!user.enabled && String(user.id) !== String(selectedUserId)) {
        return;
      }
      var label = user.fullName + ' (' + user.username + ')';
      if (!user.enabled) {
        label += ' [disabled]';
      }
      var option = el('option', null, label);
      option.value = String(user.id);
      if (String(user.id) === String(selectedUserId)) {
        option.selected = true;
        foundSelected = true;
      }
      selectEl.appendChild(option);
    });

    if (!foundSelected && selectedUserId) {
      var fallback = el('option', null, (currentAssignedName || ('User #' + selectedUserId)) + ' [unavailable]');
      fallback.value = String(selectedUserId);
      fallback.selected = true;
      selectEl.appendChild(fallback);
    }
  }

  function populateCreateTaskAssignees() {
    var select = document.getElementById('createTaskAssigneeId');
    if (!select) {
      return;
    }
    buildAssigneeOptions(select, select.value || '', null);
  }

  function filterAdminTasks(tasks, filterValue) {
    if (filterValue === 'OPEN_POOL') {
      return tasks.filter(function (t) {
        return t.assignedToId === null && t.status !== 'COMPLETED';
      });
    }
    if (filterValue === 'ASSIGNED') {
      return tasks.filter(function (t) {
        return t.assignedToId !== null;
      });
    }
    if (filterValue === 'COMPLETED') {
      return tasks.filter(function (t) {
        return t.status === 'COMPLETED';
      });
    }
    return tasks;
  }

  function renderAdminTasks() {
    var container = document.getElementById('adminTasksContainer');
    var filterEl = document.getElementById('adminTasksFilter');
    if (!container) {
      return;
    }
    var filterValue = filterEl ? filterEl.value : 'ALL';
    var filtered = filterAdminTasks(state.adminTasks, filterValue);

    clearNode(container);
    if (filtered.length === 0) {
      container.appendChild(buildEmptyState('No tasks match the selected filter.'));
      return;
    }

    var table = el('table', 'portal-table');
    var thead = el('thead');
    var headRow = el('tr');
    ['Deadline', 'Client', 'Task', 'Status', 'Assignee', 'Billing', 'Action'].forEach(function (heading) {
      headRow.appendChild(el('th', null, heading));
    });
    thead.appendChild(headRow);
    table.appendChild(thead);

    var tbody = el('tbody');
    tbody.id = 'adminTasksBody';
    filtered.forEach(function (task) {
      var isPool = task.assignedToId === null && task.status !== 'COMPLETED';
      var tr = el('tr', isPool ? 'open-pool-row' : null);

      tr.appendChild(el('td', null, task.deadline || '—'));
      tr.appendChild(el('td', null, task.clientName || '—'));

      var titleTd = el('td');
      titleTd.appendChild(el('strong', null, task.title || 'Untitled'));
      if (isPool) {
        titleTd.appendChild(document.createTextNode(' '));
        titleTd.appendChild(buildBadge('Open pool', 'open'));
      }
      if (task.description) {
        titleTd.appendChild(el('div', 'portal-muted', task.description));
      }
      tr.appendChild(titleTd);

      var statusTd = el('td');
      statusTd.appendChild(buildStatusSelect(task.status, function (nextStatus) {
        handleAdminStatusUpdate(task.id, nextStatus);
      }));
      tr.appendChild(statusTd);

      var assigneeTd = el('td');
      var assigneeSelect = el('select', 'form-control');
      assigneeSelect.setAttribute('aria-label', 'Assignee for task ' + task.id);
      buildAssigneeOptions(assigneeSelect, task.assignedToId, task.assignedToName);
      assigneeTd.appendChild(assigneeSelect);
      tr.appendChild(assigneeTd);

      var billingTd = el('td');
      var amountText = task.amount !== null && task.amount !== undefined
        ? 'INR ' + Number(task.amount).toFixed(2)
        : '—';
      billingTd.appendChild(el('div', null, amountText));
      if (task.billingStatus) {
        billingTd.appendChild(buildBadge(task.billingStatus));
      }
      tr.appendChild(billingTd);

      var actionTd = el('td');
      var saveBtn = el('button', 'btn btn-secondary btn-sm', 'Save');
      saveBtn.type = 'button';
      saveBtn.addEventListener('click', function () {
        var rawVal = assigneeSelect.value;
        var nextId = rawVal === '' ? null : Number(rawVal);
        handleAdminAssigneeSave(task.id, nextId, saveBtn);
      });
      actionTd.appendChild(saveBtn);
      tr.appendChild(actionTd);

      tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    container.appendChild(table);
  }

  function renderAdminUsers() {
    var container = document.getElementById('teamUsersContainer');
    if (!container) {
      return;
    }
    clearNode(container);
    if (!Array.isArray(state.adminUsers) || state.adminUsers.length === 0) {
      container.appendChild(buildEmptyState('No staff accounts found.'));
      return;
    }

    var table = el('table', 'portal-table');
    var thead = el('thead');
    var headRow = el('tr');
    ['Username', 'Full Name', 'Role', 'Open Tasks', 'Status', 'Sign-In', 'MFA', 'Actions'].forEach(function (heading) {
      headRow.appendChild(el('th', null, heading));
    });
    thead.appendChild(headRow);
    table.appendChild(thead);

    var tbody = el('tbody');
    tbody.id = 'teamUsersBody';
    state.adminUsers.forEach(function (user) {
      var tr = el('tr');
      tr.appendChild(el('td', null, user.username));
      tr.appendChild(el('td', null, user.fullName));
      tr.appendChild(el('td', null, user.role));
      tr.appendChild(el('td', null, String(user.openTaskCount || 0)));

      var statusTd = el('td');
      statusTd.appendChild(buildBadge(user.enabled ? 'Enabled' : 'Disabled', user.enabled ? 'ok' : 'disabled'));
      if (user.mustChangePassword) {
        statusTd.appendChild(document.createTextNode(' '));
        statusTd.appendChild(buildBadge('Temp PW pending', 'open'));
      }
      tr.appendChild(statusTd);

      var signInTd = el('td');
      if (user.neverSignedIn) {
        var deadline = user.tempPasswordExpiresAt || user.mfaEnrollmentExpiresAt;
        var expired = Boolean(deadline && new Date(deadline).getTime() < Date.now());
        signInTd.appendChild(buildBadge(expired ? 'Never signed in (expired)' : 'Never signed in', expired ? 'disabled' : 'open'));
      } else {
        var activeBadge = buildBadge('Signed in', 'ok');
        if (user.lastLoginAt) {
          activeBadge.title = 'Last sign-in: ' + user.lastLoginAt;
        }
        signInTd.appendChild(activeBadge);
      }
      tr.appendChild(signInTd);

      var mfaTd = el('td');
      mfaTd.appendChild(buildBadge(user.mfaEnabled ? 'Enrolled' : 'Pending setup', user.mfaEnabled ? 'ok' : 'open'));
      tr.appendChild(mfaTd);

      var actionTd = el('td');
      var actionWrap = el('div', 'portal-inline-actions');

      var toggleBtn = el('button', 'btn btn-secondary btn-sm', user.enabled ? 'Disable' : 'Enable');
      toggleBtn.type = 'button';
      toggleBtn.setAttribute('data-toggle-user-id', String(user.id));
      toggleBtn.addEventListener('click', function () {
        handleToggleUserEnabled(user, toggleBtn);
      });
      actionWrap.appendChild(toggleBtn);

      var resetBtn = el('button', 'btn btn-secondary btn-sm', 'Set Temp PW');
      resetBtn.type = 'button';
      actionWrap.appendChild(resetBtn);

      var resetMfaBtn = el('button', 'btn btn-secondary btn-sm', 'Reset MFA');
      resetMfaBtn.type = 'button';
      resetMfaBtn.setAttribute('data-reset-mfa-user-id', String(user.id));
      resetMfaBtn.addEventListener('click', function () {
        openResetMfaDialog(user);
      });
      actionWrap.appendChild(resetMfaBtn);

      var resetPanel = el('div', 'portal-inline-actions');
      resetPanel.hidden = true;
      var pwInput = el('input', 'form-control');
      pwInput.type = 'password';
      pwInput.placeholder = 'Temp PW (min 12, 24h)';
      pwInput.minLength = 12;
      var pwSaveBtn = el('button', 'btn btn-primary btn-sm', 'Issue Temp PW');
      pwSaveBtn.type = 'button';
      pwSaveBtn.addEventListener('click', function () {
        handleAdminResetPassword(user, pwInput, pwSaveBtn, resetPanel);
      });
      resetPanel.appendChild(pwInput);
      resetPanel.appendChild(pwSaveBtn);

      resetBtn.addEventListener('click', function () {
        resetPanel.hidden = !resetPanel.hidden;
        if (!resetPanel.hidden) {
          pwInput.focus();
        }
      });

      actionTd.appendChild(actionWrap);
      actionTd.appendChild(resetPanel);
      tr.appendChild(actionTd);

      tbody.appendChild(tr);
    });
    table.appendChild(tbody);
    container.appendChild(table);
  }

  async function refreshAdminWorkspace() {
    var adminTasksEl = document.getElementById('adminTasksContainer');
    if (!adminTasksEl) {
      return;
    }
    try {
      var results = await Promise.all([
        portalFetchJson('/api/portal/tasks'),
        portalFetchJson('/api/portal/users'),
        portalFetchJson('/api/portal/clients')
      ]);
      state.adminTasks = Array.isArray(results[0]) ? results[0] : [];
      state.adminUsers = Array.isArray(results[1]) ? results[1] : [];
      state.adminClients = Array.isArray(results[2]) ? results[2] : [];

      renderAdminUsers();
      populateClientSelect(state.adminClients);
      populateCreateTaskAssignees();
      renderAdminTasks();
    } catch (err) {
      showBanner(err.message, 'error');
    }
  }

  async function handleAdminAssigneeSave(taskId, assigneeId, button) {
    hideBanner();
    button.disabled = true;
    try {
      var updated = await portalFetchJson('/api/portal/tasks/' + encodeURIComponent(taskId) + '/assignee', {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ assigneeId: assigneeId })
      });
      var label = updated.assignedToName ? ('assigned to ' + updated.assignedToName) : 'moved to open pool';
      showBanner('Task "' + updated.title + '" ' + label + '.', 'success');
      await refreshAdminWorkspace();
    } catch (err) {
      showBanner(err.message, 'error');
    } finally {
      button.disabled = false;
    }
  }

  async function handleAdminStatusUpdate(taskId, nextStatus) {
    hideBanner();
    try {
      await portalFetchJson('/api/portal/tasks/' + encodeURIComponent(taskId) + '/status', {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ status: nextStatus })
      });
      showBanner('Updated task #' + taskId + ' to ' + nextStatus + '.', 'success');
      await refreshAdminWorkspace();
    } catch (err) {
      showBanner(err.message, 'error');
      await refreshAdminWorkspace();
    }
  }

  async function handleToggleUserEnabled(user, button) {
    hideBanner();
    var targetEnabled = !user.enabled;
    button.disabled = true;
    try {
      var updated = await portalFetchJson('/api/portal/users/' + encodeURIComponent(user.id) + '/enabled', {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ enabled: targetEnabled })
      });
      var note = 'Updated ' + updated.username + ' -> ' + (updated.enabled ? 'Enabled' : 'Disabled') + '.';
      if (!updated.enabled && updated.openTaskCount > 0) {
        note += ' Warning: ' + updated.openTaskCount + ' uncompleted task(s) remain assigned to this user until reassigned.';
      }
      showBanner(note, 'success');
      await refreshAdminWorkspace();
    } catch (err) {
      showBanner(err.message, 'error');
    } finally {
      button.disabled = false;
    }
  }

  async function handleAdminResetPassword(user, pwInput, button, resetPanel) {
    hideBanner();
    var newPassword = pwInput.value || '';
    button.disabled = true;
    try {
      await portalFetchJson('/api/portal/users/' + encodeURIComponent(user.id) + '/password', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ newPassword: newPassword })
      });
      pwInput.value = '';
      resetPanel.hidden = true;
      showBanner(
        'Issued temporary password for ' + user.username + ' (expires in 24h); active sessions invalidated and password change required at next sign-in.',
        'success'
      );
      await refreshAdminWorkspace();
    } catch (err) {
      showBanner(err.message, 'error');
    } finally {
      button.disabled = false;
    }
  }

  var pendingMfaResetUser = null;

  function openResetMfaDialog(user) {
    var dialog = document.getElementById('resetMfaDialog');
    var summary = document.getElementById('resetMfaDialogSummary');
    var ownCodeGroup = document.getElementById('resetMfaOwnCodeGroup');
    var ownCodeInput = document.getElementById('resetMfaOwnCodeInput');
    var currentUserEl = document.getElementById('portalCurrentUser');
    var currentUsername = currentUserEl ? currentUserEl.textContent.trim().toLowerCase() : '';
    var isSelf = currentUsername === (user.username || '').toLowerCase();

    pendingMfaResetUser = user;
    if (!dialog) {
      return;
    }
    if (summary) {
      summary.textContent =
        'Reset TOTP MFA for ' + user.username + '? Existing sessions will be signed out immediately and MFA re-enrollment will be required on next login.';
    }
    if (ownCodeGroup && ownCodeInput) {
      ownCodeInput.value = '';
      ownCodeGroup.hidden = !(isSelf && user.mfaEnabled);
    }
    if (typeof dialog.showModal === 'function') {
      dialog.showModal();
    } else {
      dialog.setAttribute('open', 'open');
    }
  }

  function closeResetMfaDialog() {
    var dialog = document.getElementById('resetMfaDialog');
    pendingMfaResetUser = null;
    if (!dialog) {
      return;
    }
    if (typeof dialog.close === 'function' && dialog.open) {
      dialog.close();
    } else {
      dialog.removeAttribute('open');
    }
  }

  function wireResetMfaDialog() {
    var dialog = document.getElementById('resetMfaDialog');
    var confirmBtn = document.getElementById('resetMfaConfirmBtn');
    var cancelBtn = document.getElementById('resetMfaCancelBtn');
    if (!dialog || !confirmBtn || !cancelBtn) {
      return;
    }
    cancelBtn.addEventListener('click', closeResetMfaDialog);
    confirmBtn.addEventListener('click', async function () {
      if (!pendingMfaResetUser) {
        closeResetMfaDialog();
        return;
      }
      var target = pendingMfaResetUser;
      var ownCodeInput = document.getElementById('resetMfaOwnCodeInput');
      var payload = {};
      if (ownCodeInput && ownCodeInput.value.trim()) {
        payload.currentCode = ownCodeInput.value.trim();
      }
      hideBanner();
      confirmBtn.disabled = true;
      try {
        await portalFetchJson('/api/portal/users/' + encodeURIComponent(target.id) + '/mfa/reset', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(payload)
        });
        closeResetMfaDialog();
        showBanner('Reset MFA for ' + target.username + '. Sessions invalidated; re-enrollment forced at next sign-in.', 'success');
        await refreshAdminWorkspace();
      } catch (err) {
        closeResetMfaDialog();
        showBanner(err.message, 'error');
      } finally {
        confirmBtn.disabled = false;
      }
    });
  }

  function wireCreateClientForm() {
    var form = document.getElementById('createClientForm');
    if (!form) {
      return;
    }
    form.addEventListener('submit', async function (event) {
      event.preventDefault();
      hideBanner();
      var submitBtn = document.getElementById('createClientSubmitBtn');
      submitBtn.disabled = true;
      try {
        var created = await portalFetchJson('/api/portal/clients', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            name: document.getElementById('newClientName').value.trim(),
            phone: document.getElementById('newClientPhone').value.trim(),
            pan: document.getElementById('newClientPan').value.trim() || null,
            gstin: document.getElementById('newClientGstin').value.trim() || null,
            email: document.getElementById('newClientEmail').value.trim() || null,
            officeHub: document.getElementById('newClientHub').value
          })
        });
        form.reset();
        showBanner('Created client "' + created.name + '" (' + created.officeHub + ').', 'success');
        await refreshAdminWorkspace();
      } catch (err) {
        showBanner(err.message, 'error');
      } finally {
        submitBtn.disabled = false;
      }
    });
  }

  function wireCreateTaskForm() {
    var form = document.getElementById('createTaskForm');
    if (!form) {
      return;
    }
    form.addEventListener('submit', async function (event) {
      event.preventDefault();
      hideBanner();
      var clientIdVal = document.getElementById('createTaskClientId').value;
      var assigneeVal = document.getElementById('createTaskAssigneeId').value;
      var submitBtn = document.getElementById('createTaskSubmitBtn');
      submitBtn.disabled = true;
      try {
        var created = await portalFetchJson('/api/portal/tasks', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            title: document.getElementById('createTaskTitle').value.trim(),
            description: document.getElementById('createTaskDescription').value.trim(),
            status: 'PENDING',
            deadline: document.getElementById('createTaskDeadline').value,
            clientId: clientIdVal ? Number(clientIdVal) : null,
            assignedToId: assigneeVal ? Number(assigneeVal) : null,
            amount: document.getElementById('createTaskAmount').value || '0.00'
          })
        });
        form.reset();
        document.getElementById('createTaskAmount').value = '0.00';
        var dest = created.assignedToName ? ('assigned to ' + created.assignedToName) : 'placed in open pool';
        showBanner('Created task "' + created.title + '" (' + dest + ').', 'success');
        await refreshAdminWorkspace();
      } catch (err) {
        showBanner(err.message, 'error');
      } finally {
        submitBtn.disabled = false;
      }
    });
  }

  function wireCreateStaffUserForm() {
    var form = document.getElementById('createStaffUserForm');
    if (!form) {
      return;
    }
    form.addEventListener('submit', async function (event) {
      event.preventDefault();
      hideBanner();
      var submitBtn = document.getElementById('createStaffSubmitBtn');
      submitBtn.disabled = true;
      try {
        var created = await portalFetchJson('/api/portal/users', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            username: document.getElementById('newStaffUsername').value.trim(),
            fullName: document.getElementById('newStaffFullName').value.trim(),
            role: document.getElementById('newStaffRole').value,
            password: document.getElementById('newStaffPassword').value
          })
        });
        form.reset();
        showBanner(
          'Created ' + created.username + ' (' + created.role + ') with a 24h temporary password. They must set a new password before enrolling MFA.',
          'success'
        );
        await refreshAdminWorkspace();
      } catch (err) {
        showBanner(err.message, 'error');
      } finally {
        submitBtn.disabled = false;
      }
    });
  }

  function wireChangeOwnPasswordForm() {
    var form = document.getElementById('changePasswordForm');
    if (!form) {
      return;
    }
    form.addEventListener('submit', async function (event) {
      event.preventDefault();
      hideBanner();
      var submitBtn = document.getElementById('changePasswordSubmitBtn');
      submitBtn.disabled = true;
      try {
        await portalFetchJson('/api/portal/me/password', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            currentPassword: document.getElementById('currentPasswordInput').value,
            newPassword: document.getElementById('newPasswordInput').value
          })
        });
        form.reset();
        showBanner('Your password has been updated. All other sessions have been signed out.', 'success');
      } catch (err) {
        showBanner(err.message, 'error');
      } finally {
        submitBtn.disabled = false;
      }
    });
  }

  function wireRegenerateRecoveryForm() {
    var form = document.getElementById('regenRecoveryForm');
    if (!form) {
      return;
    }
    form.addEventListener('submit', async function (event) {
      event.preventDefault();
      hideBanner();
      var codeInput = document.getElementById('regenTotpCode');
      var outputEl = document.getElementById('regenRecoveryOutput');
      var submitBtn = document.getElementById('regenRecoverySubmitBtn');
      submitBtn.disabled = true;
      try {
        var result = await portalFetchJson('/api/portal/mfa/recovery-codes/regenerate', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ code: codeInput.value.trim() })
        });
        form.reset();
        if (outputEl && Array.isArray(result.recoveryCodes)) {
          clearNode(outputEl);
          outputEl.appendChild(
            el('div', 'portal-alert portal-alert--error', 'Shown once only: copy these new recovery codes offline now. Previous unused codes are now void.')
          );
          var grid = el('ul', 'portal-recovery-grid');
          result.recoveryCodes.forEach(function (c) {
            var item = el('li');
            item.appendChild(el('code', 'recovery-code-item', c));
            grid.appendChild(item);
          });
          outputEl.appendChild(grid);
          outputEl.hidden = false;
        }
        showBanner('Generated 10 fresh single-use MFA recovery codes.', 'success');
      } catch (err) {
        showBanner(err.message, 'error');
      } finally {
        submitBtn.disabled = false;
      }
    });
  }

  function wireDiagnosticButtons() {
    document.querySelectorAll('[data-portal-fetch]').forEach(function (button) {
      button.addEventListener('click', async function () {
        var endpoint = button.getAttribute('data-endpoint');
        var targetId = button.getAttribute('data-target');
        var targetEl = document.getElementById(targetId);
        if (!endpoint || !targetEl) {
          return;
        }
        targetEl.textContent = 'Loading...';
        try {
          var data = await portalFetchJson(endpoint);
          renderDiagnosticResult(targetEl, data);
        } catch (err) {
          targetEl.textContent = err.message;
        }
      });
    });

    document.querySelectorAll('[data-portal-post]').forEach(function (button) {
      button.addEventListener('click', async function () {
        var endpoint = button.getAttribute('data-portal-post');
        var targetId = button.getAttribute('data-target');
        var targetEl = document.getElementById(targetId);
        if (!endpoint || !targetEl) {
          return;
        }
        targetEl.textContent = 'Submitting...';
        try {
          var data = await portalFetchJson(endpoint, { method: 'POST' });
          renderDiagnosticResult(targetEl, data);
        } catch (err) {
          targetEl.textContent = err.message;
        }
      });
    });
  }

  document.addEventListener('DOMContentLoaded', function () {
    var alertClose = document.getElementById('portalAlertClose');
    if (alertClose) {
      alertClose.addEventListener('click', hideBanner);
    }

    var refreshOpenBtn = document.getElementById('refreshOpenPoolBtn');
    if (refreshOpenBtn) {
      refreshOpenBtn.addEventListener('click', refreshEmployeeWorkspace);
    }
    var refreshMyBtn = document.getElementById('refreshMyTasksBtn');
    if (refreshMyBtn) {
      refreshMyBtn.addEventListener('click', refreshEmployeeWorkspace);
    }

    var adminFilter = document.getElementById('adminTasksFilter');
    if (adminFilter) {
      adminFilter.addEventListener('change', renderAdminTasks);
    }
    var refreshAdminBtn = document.getElementById('refreshAdminTasksBtn');
    if (refreshAdminBtn) {
      refreshAdminBtn.addEventListener('click', refreshAdminWorkspace);
    }
    var refreshTeamBtn = document.getElementById('refreshTeamBtn');
    if (refreshTeamBtn) {
      refreshTeamBtn.addEventListener('click', refreshAdminWorkspace);
    }

    wireDiagnosticButtons();
    wireCreateClientForm();
    wireCreateTaskForm();
    wireCreateStaffUserForm();
    wireResetMfaDialog();
    wireChangeOwnPasswordForm();
    wireRegenerateRecoveryForm();

    if (document.getElementById('employeeTaskWorkspace')) {
      refreshEmployeeWorkspace();
    }
    if (document.getElementById('adminTasksContainer')) {
      refreshAdminWorkspace();
    }
  });
})();
