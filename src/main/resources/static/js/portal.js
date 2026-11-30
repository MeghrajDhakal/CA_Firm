(function () {
  'use strict';

  function getCsrfToken() {
    const meta = document.querySelector('meta[name="_csrf"]');
    if (meta && meta.content) return meta.content;
    const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
    return match ? decodeURIComponent(match[1]) : '';
  }

  function getCsrfHeader() {
    const meta = document.querySelector('meta[name="_csrf_header"]');
    return (meta && meta.content) ? meta.content : 'X-XSRF-TOKEN';
  }

  async function portalFetchJson(url, options) {
    const opts = Object.assign({ credentials: 'same-origin' }, options || {});
    const headers = Object.assign({}, opts.headers || {});
    const method = (opts.method || 'GET').toUpperCase();
    if (method !== 'GET' && method !== 'HEAD') {
      const token = getCsrfToken();
      if (token) {
        headers[getCsrfHeader()] = token;
      }
    }
    opts.headers = headers;
    const response = await fetch(url, opts);
    if (!response.ok) {
      throw new Error('Request failed: HTTP ' + response.status);
    }
    return response.json();
  }

  function renderPre(targetId, data) {
    const el = document.getElementById(targetId);
    if (!el) return;
    el.textContent = '';
    const pre = document.createElement('pre');
    pre.style.overflowX = 'auto';
    pre.style.fontSize = '0.8rem';
    pre.textContent = JSON.stringify(data, null, 2);
    el.appendChild(pre);
  }

  document.addEventListener('DOMContentLoaded', () => {
    document.querySelectorAll('[data-portal-fetch]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const endpoint = btn.getAttribute('data-endpoint');
        const targetId = btn.getAttribute('data-target');
        if (!endpoint || !targetId) return;
        try {
          const data = await portalFetchJson(endpoint);
          renderPre(targetId, data);
        } catch (err) {
          renderPre(targetId, { error: err.message });
        }
      });
    });

    document.querySelectorAll('[data-portal-post]').forEach((btn) => {
      btn.addEventListener('click', async () => {
        const endpoint = btn.getAttribute('data-portal-post');
        const targetId = btn.getAttribute('data-target');
        if (!endpoint || !targetId) return;
        try {
          const data = await portalFetchJson(endpoint, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: '{}'
          });
          renderPre(targetId, data);
        } catch (err) {
          renderPre(targetId, { error: err.message });
        }
      });
    });
  });
})();
