/**
 * Consultation Booking, Post-Interaction Validation & Accessible Error Announcer
 * Implements :user-invalid ARIA sync (with WeakMap fallback), polite live announcements,
 * and URLSearchParams-safe WhatsApp deep link construction.
 */
(function () {
  'use strict';

  const TARGET_WHATSAPP_URL = 'https://wa.me/918798478199';

  function initAccessibleValidation() {
    const announcer = document.createElement('div');
    announcer.setAttribute('aria-live', 'polite');
    announcer.className = 'visually-hidden';
    document.body.append(announcer);

    let announceTimer;
    let announcedField;
    const flagged = new WeakSet();
    const announced = new WeakSet();
    const fallbackDirty = new WeakMap();
    const hasUserInvalid = CSS.supports('selector(:user-invalid)');

    function linkError(el, shown) {
      const errorId = el.dataset.error;
      if (!errorId) return;
      const ids = (el.getAttribute('aria-describedby') || '')
        .split(/\s+/)
        .filter((id) => id && id !== errorId);
      if (shown) ids.push(errorId);
      if (ids.length) el.setAttribute('aria-describedby', ids.join(' '));
      else el.removeAttribute('aria-describedby');
    }

    function spokenText(node) {
      const copy = node.cloneNode(true);
      copy.querySelectorAll('[aria-hidden="true"]').forEach((n) => n.remove());
      copy.querySelectorAll('[role="img"][aria-label]').forEach((n) => {
        n.replaceWith(`${n.getAttribute('aria-label')}: `);
      });
      return copy.textContent.replace(/\s+/g, ' ').trim();
    }

    function announceError(el) {
      const errorEl = el.dataset.error ? document.getElementById(el.dataset.error) : null;
      if (!errorEl) return;
      const label = el.labels?.[0] ? `${spokenText(el.labels[0])}: ` : '';
      clearTimeout(announceTimer);
      announcer.textContent = '';
      announcedField = el;
      announceTimer = setTimeout(() => {
        announcer.textContent = label + spokenText(errorEl);
      }, 500);
    }

    function isFieldUserInvalid(el) {
      if (hasUserInvalid) return el.matches(':user-invalid');
      const state = fallbackDirty.get(el);
      return Boolean(state && state.hasBlurred && state.hasInteracted && !el.validity.valid);
    }

    function syncAria(el, announce = false) {
      if (!el.matches?.('input, select, textarea')) return;
      const invalid = isFieldUserInvalid(el);

      if (!hasUserInvalid) {
        const state = fallbackDirty.get(el);
        const touched = Boolean(state && state.hasBlurred && state.hasInteracted);
        el.classList.toggle('user-invalid-fallback', touched && !el.validity.valid);
        el.classList.toggle('user-valid-fallback', touched && el.validity.valid);
      }

      if (invalid) {
        if (announce && !announced.has(el)) {
          announceError(el);
          announced.add(el);
        }
        el.setAttribute('aria-invalid', 'true');
        linkError(el, true);
        flagged.add(el);
      } else if (flagged.has(el) || el.getAttribute('aria-invalid') !== 'true') {
        el.setAttribute('aria-invalid', 'false');
        linkError(el, false);
        flagged.delete(el);
        announced.delete(el);
        if (announcedField === el) {
          clearTimeout(announceTimer);
          announcer.textContent = '';
        }
      }
    }

    document.querySelectorAll('input, select, textarea').forEach((el) => syncAria(el));

    document.addEventListener(
      'blur',
      (e) => {
        const el = e.target;
        if (!hasUserInvalid && el.matches?.('input, select, textarea')) {
          const state = fallbackDirty.get(el) || { hasInteracted: false, hasBlurred: false };
          state.hasBlurred = true;
          fallbackDirty.set(el, state);
        }
        syncAria(el, true);
      },
      true
    );

    document.addEventListener('input', (e) => {
      const el = e.target;
      if (!el.matches?.('input, select, textarea')) return;
      el.setCustomValidity('');
      if (!hasUserInvalid) {
        const state = fallbackDirty.get(el) || { hasInteracted: false, hasBlurred: false };
        state.hasInteracted = true;
        fallbackDirty.set(el, state);
      }
      if (el.hasAttribute('aria-invalid')) syncAria(el);
    });

    document.addEventListener(
      'change',
      (e) => {
        const el = e.target;
        if (!hasUserInvalid && el.matches?.('input, select, textarea')) {
          const state = fallbackDirty.get(el) || { hasInteracted: false, hasBlurred: false };
          state.hasInteracted = true;
          fallbackDirty.set(el, state);
        }
        syncAria(el, true);
      },
      true
    );

    document.addEventListener(
      'invalid',
      (e) => {
        const el = e.target;
        if (!hasUserInvalid && el.matches?.('input, select, textarea')) {
          fallbackDirty.set(el, { hasInteracted: true, hasBlurred: true });
        }
        announced.add(el);
        syncAria(el);
      },
      true
    );

    document.addEventListener(
      'reset',
      (e) => {
        const form = e.target;
        if (!form.elements) return;
        setTimeout(() => {
          for (const control of form.elements) {
            fallbackDirty.delete(control);
            control.classList.remove('user-invalid-fallback', 'user-valid-fallback');
            syncAria(control);
          }
        });
      },
      true
    );
  }

  function getConsultationData() {
    const nameInput = document.getElementById('consultName');
    const phoneInput = document.getElementById('consultPhone');
    const officeSelect = document.getElementById('consultOffice');
    const modeSelect = document.getElementById('consultMode');
    const notesTextarea = document.getElementById('consultNotes');
    const selectedRadio = document.querySelector('input[name="practice_area"]:checked');

    const clientName = nameInput ? nameInput.value.trim() : '';
    const clientPhone = phoneInput ? phoneInput.value.trim() : '';

    let practiceArea = 'Income Tax Advisory';
    if (selectedRadio) {
      const parentLabel = selectedRadio.closest('label');
      const spanText = parentLabel ? parentLabel.querySelector('span') : null;
      practiceArea = spanText ? spanText.textContent.trim() : selectedRadio.value;
    }

    const officeText =
      officeSelect && officeSelect.options[officeSelect.selectedIndex]
        ? officeSelect.options[officeSelect.selectedIndex].text
        : 'Guwahati Office (Assam)';

    const modeText =
      modeSelect && modeSelect.options[modeSelect.selectedIndex]
        ? modeSelect.options[modeSelect.selectedIndex].text
        : 'In-Person at Office';

    const notes = notesTextarea ? notesTextarea.value.trim() : '';

    const lines = [
      '*New Consultation Request - D Bhattarai & Co*',
      '----------------------------------------',
      `*Client / Entity:* ${clientName || 'Not specified'}`,
      `*Contact Phone:* ${clientPhone || 'Not specified'}`,
      `*Practice Area:* ${practiceArea}`,
      `*Preferred Office Hub:* ${officeText}`,
      `*Consultation Mode:* ${modeText}`
    ];

    if (notes) {
      lines.push(`*Requirement Details:* ${notes}`);
    }

    lines.push(
      '----------------------------------------',
      'Hello D Bhattarai & Co, I would like to schedule a consultation with these details. Please confirm availability.'
    );

    const waUrl = new URL(TARGET_WHATSAPP_URL);
    waUrl.searchParams.set('text', lines.join('\n'));

    return {
      clientName,
      clientPhone,
      practiceArea,
      officeText,
      modeText,
      notes,
      whatsappUrl: waUrl.toString()
    };
  }

  function showConsultationSuccess(data, bookingId) {
    const waBtn = document.getElementById('consultationWhatsAppBtn');
    if (waBtn) waBtn.href = data.whatsappUrl;

    const sumRef = document.getElementById('summaryBookingId');
    const sumName = document.getElementById('summaryClientName');
    const sumPhone = document.getElementById('summaryClientPhone');
    const sumArea = document.getElementById('summaryPracticeArea');
    const sumOffice = document.getElementById('summaryOfficeMode');
    const sumNotes = document.getElementById('summaryNotes');
    const sumNotesBox = document.getElementById('summaryNotesContainer');

    if (sumRef) sumRef.textContent = bookingId ? `Ref: ${bookingId}` : 'Ready for WhatsApp';
    if (sumName) sumName.textContent = data.clientName || '—';
    if (sumPhone) sumPhone.textContent = data.clientPhone || '—';
    if (sumArea) sumArea.textContent = data.practiceArea;
    if (sumOffice) sumOffice.textContent = `${data.officeText} (${data.modeText})`;

    if (sumNotes && sumNotesBox) {
      if (data.notes) {
        sumNotes.textContent = `"${data.notes}"`;
        sumNotesBox.hidden = false;
      } else {
        sumNotesBox.hidden = true;
      }
    }

    const form = document.getElementById('consultationForm');
    const successCard = document.getElementById('bookingSuccess');
    const successHeading = document.getElementById('bookingSuccessHeading');
    if (form && successCard) {
      form.hidden = true;
      successCard.hidden = false;
      successCard.scrollIntoView({ behavior: 'smooth', block: 'center' });
      if (successHeading) successHeading.focus({ preventScroll: true });
    }
  }

  function initConsultation() {
    initAccessibleValidation();

    const form = document.getElementById('consultationForm');
    const bookAnotherBtn = document.getElementById('bookAnotherBtn');
    if (!form) return;

    const syncWhatsAppLink = () => {
      const data = getConsultationData();
      const waBtn = document.getElementById('consultationWhatsAppBtn');
      if (waBtn) waBtn.href = data.whatsappUrl;
    };

    form.addEventListener('input', syncWhatsAppLink);
    form.addEventListener('change', syncWhatsAppLink);
    syncWhatsAppLink();

    if (bookAnotherBtn) {
      bookAnotherBtn.addEventListener('click', () => {
        const successCard = document.getElementById('bookingSuccess');
        form.reset();
        if (successCard) successCard.hidden = true;
        form.hidden = false;
        form.scrollIntoView({ behavior: 'smooth', block: 'start' });
        const firstRadio = form.querySelector('input[name="practice_area"]');
        if (firstRadio) firstRadio.focus({ preventScroll: true });
      });
    }
  }

  window.getConsultationData = getConsultationData;
  window.showConsultationSuccess = showConsultationSuccess;

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', initConsultation);
  } else {
    initConsultation();
  }
})();
