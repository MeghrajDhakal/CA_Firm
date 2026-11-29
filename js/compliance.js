/**
 * Realtime Statutory Compliance Radar & Interactive Calendar Engine
 * Renders monthly statutory markers, urgency calculations, accessible controls,
 * and cross-links practice areas to the Consultation Hub without inline handlers.
 */
(function () {
  'use strict';

  let complianceItems = [
    {
      id: 'gstr-3b',
      dueDay: 20,
      frequency: 'monthly',
      fixedTitle: 'GSTR-3B Monthly Return',
      displayDate: '20th Every Month',
      desc: 'Summary return of outward supplies & input tax credit (ITC) for regular taxpayers.',
      penalty: 'Penalty: ₹50/day',
      actionText: 'File Now',
      practiceArea: 'gst'
    },
    {
      id: 'advance-tax',
      tranches: [
        { month: 5, day: 15, name: '1st Tranche (15%)' },
        { month: 8, day: 15, name: '2nd Tranche (45%)' },
        { month: 11, day: 15, name: '3rd Tranche (75%)' },
        { month: 2, day: 15, name: '4th Tranche (100%)' }
      ],
      frequency: 'quarterly',
      fixedTitle: 'Advance Tax (Tranche)',
      displayDate: '15th Mar / Jun / Sep / Dec',
      desc: 'Installment of assessed tax liability for companies and individuals with tax > ₹10,000.',
      penalty: 'Sec 234B/C Interest',
      actionText: 'Calculate Tax',
      practiceArea: 'income_tax'
    },
    {
      id: 'tds-challan',
      dueDay: 7,
      frequency: 'monthly',
      fixedTitle: 'TDS / TCS Challan Deposit',
      displayDate: '7th Every Month',
      desc: 'Deposit of tax deducted at source for salaries, contractor payments & rent.',
      penalty: 'Challan 281',
      actionText: 'Advisory',
      practiceArea: 'income_tax'
    },
    {
      id: 'mca-filing',
      dueDay: 31,
      dueMonth: 9,
      frequency: 'annual',
      fixedTitle: 'MCA V3 Portal (AOC-4 / MGT-7)',
      displayDate: '31st October',
      desc: 'Annual financial statement and solvency returns for companies & LLPs in India.',
      penalty: 'Dir-3 KYC Active',
      actionText: 'Assist Me',
      practiceArea: 'company_llp'
    }
  ];

  const MONTH_NAMES = [
    'January', 'February', 'March', 'April', 'May', 'June',
    'July', 'August', 'September', 'October', 'November', 'December'
  ];

  const todayInitial = new Date();
  let calendarViewYear = todayInitial.getFullYear();
  let calendarViewMonth = todayInitial.getMonth();
  let activeReferenceDate = new Date(todayInitial);
  let activeFilterCategory = 'all';

  function updateRealTimeClock() {
    const now = new Date();
    const datePart = now.toLocaleDateString('en-IN', {
      timeZone: 'Asia/Kolkata',
      weekday: 'short',
      day: 'numeric',
      month: 'short',
      year: 'numeric'
    });
    const timePart = now.toLocaleTimeString('en-IN', {
      timeZone: 'Asia/Kolkata',
      hour: '2-digit',
      minute: '2-digit',
      hour12: true
    });
    const clockEl = document.getElementById('realtimeLiveClock');
    if (clockEl) {
      clockEl.textContent = `${datePart} • ${timePart}`;
    }
  }

  function getNextDueDate(item, refDate) {
    const year = refDate.getFullYear();
    const month = refDate.getMonth();
    const day = refDate.getDate();

    if (item.frequency === 'monthly') {
      return day > item.dueDay
        ? new Date(year, month + 1, item.dueDay)
        : new Date(year, month, item.dueDay);
    }

    if (item.frequency === 'quarterly' && Array.isArray(item.tranches)) {
      const candidates = [];
      for (const t of item.tranches) {
        candidates.push(new Date(year, t.month, t.day));
        candidates.push(new Date(year + 1, t.month, t.day));
      }
      candidates.sort((a, b) => a - b);
      const refZero = new Date(year, month, day);
      return (
        candidates.find((d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()) >= refZero) ||
        candidates[0]
      );
    }

    if (item.frequency === 'annual') {
      const targetMonth = item.dueMonth !== undefined ? item.dueMonth : 9;
      let due = new Date(year, targetMonth, item.dueDay);
      const refZero = new Date(year, month, day);
      if (due < refZero) {
        due = new Date(year + 1, targetMonth, item.dueDay);
      }
      return due;
    }

    return new Date(year, month, item.dueDay || 15);
  }

  function calculateUrgency(dueDate, refDate) {
    const d1 = new Date(dueDate.getFullYear(), dueDate.getMonth(), dueDate.getDate());
    const d2 = new Date(refDate.getFullYear(), refDate.getMonth(), refDate.getDate());
    const daysLeft = Math.round((d1 - d2) / (1000 * 60 * 60 * 24));

    if (daysLeft < 0) {
      const absDays = Math.abs(daysLeft);
      return {
        daysLeft,
        category: 'critical',
        statusBadge: 'Overdue',
        pillClass: 'status-pill--critical',
        iconName: 'error',
        daysLeftText: `Overdue by ${absDays} Day${absDays > 1 ? 's' : ''}`,
        textColor: 'var(--status-urgent-fg)'
      };
    }

    if (daysLeft === 0) {
      return {
        daysLeft,
        category: 'critical',
        statusBadge: 'Due Today',
        pillClass: 'status-pill--critical',
        iconName: 'error',
        daysLeftText: 'Due Today',
        textColor: 'var(--status-urgent-fg)'
      };
    }

    if (daysLeft <= 7) {
      return {
        daysLeft,
        category: 'critical',
        statusBadge: 'Critical',
        pillClass: 'status-pill--critical',
        iconName: 'error',
        daysLeftText: daysLeft === 1 ? 'Due Tomorrow' : `Due in ${daysLeft} Days`,
        textColor: 'var(--status-urgent-fg)'
      };
    }

    if (daysLeft <= 15) {
      return {
        daysLeft,
        category: 'upcoming',
        statusBadge: 'Upcoming',
        pillClass: 'status-pill--upcoming',
        iconName: 'schedule',
        daysLeftText: `Due in ${daysLeft} Days`,
        textColor: 'var(--status-warn-fg)'
      };
    }

    return {
      daysLeft,
      category: 'open',
      statusBadge: 'Open Window',
      pillClass: 'status-pill--open',
      iconName: 'check_circle',
      daysLeftText: `${daysLeft} Days Left`,
      textColor: 'var(--status-ok-fg)'
    };
  }

  function getFiscalYearLabel(refDate) {
    const year = refDate.getFullYear();
    const month = refDate.getMonth();
    const fyStart = month >= 3 ? year : year - 1;
    const fyEndShort = String((fyStart + 1) % 100).padStart(2, '0');
    const quarter =
      month >= 3 && month <= 5 ? 'Q1' :
      month >= 6 && month <= 8 ? 'Q2' :
      month >= 9 && month <= 11 ? 'Q3' : 'Q4';
    return `${quarter} FY ${fyStart}-${fyEndShort}`;
  }

  function createDot(cls, title) {
    const dot = document.createElement('span');
    dot.className = `cal-dot ${cls}`;
    dot.setAttribute('aria-hidden', 'true');
    if (title) dot.dataset.tooltip = title;
    return dot;
  }

  function renderRealtimeCalendar() {
    const titleEl = document.getElementById('calendarMonthYearTitle');
    const gridEl = document.getElementById('calendarDaysGrid');
    if (!titleEl || !gridEl) return;

    const monthName = MONTH_NAMES[calendarViewMonth];
    titleEl.textContent = `${monthName} ${calendarViewYear}`;

    const today = new Date();
    const isViewingLiveMonth =
      calendarViewYear === today.getFullYear() && calendarViewMonth === today.getMonth();
    const subTitleEl = document.getElementById('calendarViewingSubtitle');
    if (subTitleEl) {
      subTitleEl.textContent = isViewingLiveMonth
        ? 'Synchronized Real-Time Statutory Due Dates'
        : `Browsing ${monthName} ${calendarViewYear} Statutory Cycle`;
    }

    const daysInMonth = new Date(calendarViewYear, calendarViewMonth + 1, 0).getDate();
    const firstDayIndex = new Date(calendarViewYear, calendarViewMonth, 1).getDay();
    const startDay = (firstDayIndex + 6) % 7;
    const prevMonthDays = new Date(calendarViewYear, calendarViewMonth, 0).getDate();

    const nodes = [];

    for (let i = startDay - 1; i >= 0; i--) {
      const ghost = document.createElement('div');
      ghost.className = 'cal-ghost';
      ghost.setAttribute('aria-hidden', 'true');
      ghost.textContent = String(prevMonthDays - i);
      nodes.push(ghost);
    }

    for (let d = 1; d <= daysInMonth; d++) {
      const isToday = isViewingLiveMonth && d === today.getDate();
      const isSelected =
        calendarViewYear === activeReferenceDate.getFullYear() &&
        calendarViewMonth === activeReferenceDate.getMonth() &&
        d === activeReferenceDate.getDate();

      const hasTDS = d === 7;
      const hasGSTR1 = d === 11;
      const hasAdvTax = d === 15 && [2, 5, 8, 11].includes(calendarViewMonth);
      const hasPF = d === 15;
      const hasGSTR3B = d === 20;
      const hasMCA = d === 30 || d === 31;

      const markerLabels = [];
      if (hasTDS) markerLabels.push('TDS Challan Deposit');
      if (hasGSTR1) markerLabels.push('GSTR-1 Return');
      if (hasAdvTax) markerLabels.push('Advance Tax Tranche');
      else if (hasPF) markerLabels.push('EPF & ESI Deposit');
      if (hasGSTR3B) markerLabels.push('GSTR-3B Monthly Return');
      if (hasMCA) markerLabels.push('MCA Annual Window');

      const btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'cal-day';
      if (isToday) btn.classList.add('is-today');
      if (isSelected) btn.classList.add('is-selected');
      btn.setAttribute('aria-pressed', String(isSelected));
      btn.dataset.calYear = String(calendarViewYear);
      btn.dataset.calMonth = String(calendarViewMonth);
      btn.dataset.calDay = String(d);

      const labelParts = [`${d} ${monthName} ${calendarViewYear}`];
      if (isToday) labelParts.push('Today');
      if (markerLabels.length) labelParts.push(`Statutory due: ${markerLabels.join(', ')}`);
      btn.setAttribute('aria-label', labelParts.join(' — '));

      const numSpan = document.createElement('span');
      numSpan.textContent = String(d);
      btn.appendChild(numSpan);

      const dotRow = document.createElement('span');
      dotRow.className = 'cal-dots';
      dotRow.setAttribute('aria-hidden', 'true');
      if (hasGSTR3B) dotRow.appendChild(createDot('cal-dot--gstr3b'));
      if (hasTDS) dotRow.appendChild(createDot('cal-dot--tds'));
      if (hasAdvTax || hasPF) dotRow.appendChild(createDot('cal-dot--advtax'));
      if (hasGSTR1) dotRow.appendChild(createDot('cal-dot--gstr1'));
      if (hasMCA) dotRow.appendChild(createDot('cal-dot--mca'));
      btn.appendChild(dotRow);

      nodes.push(btn);
    }

    const totalCells = startDay + daysInMonth;
    const remainingCells = (7 - (totalCells % 7)) % 7;
    for (let d = 1; d <= remainingCells; d++) {
      const ghost = document.createElement('div');
      ghost.className = 'cal-ghost';
      ghost.setAttribute('aria-hidden', 'true');
      ghost.textContent = String(d);
      nodes.push(ghost);
    }

    gridEl.replaceChildren(...nodes);
  }

  function highlightDeadlineCard(cardId) {
    const target = document.getElementById(`card-${cardId}`);
    if (!target) return;
    target.classList.remove('highlight-active-card');
    void target.offsetWidth;
    target.classList.add('highlight-active-card');
    target.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  }

  function selectCalendarDate(year, month, day) {
    activeReferenceDate = new Date(year, month, day);
    renderRealtimeCalendar();
    updateComplianceCards();

    if (day === 20) highlightDeadlineCard('gstr-3b');
    else if (day === 7) highlightDeadlineCard('tds-challan');
    else if (day === 15) highlightDeadlineCard('advance-tax');
    else if (day === 30 || day === 31) highlightDeadlineCard('mca-filing');
  }

  function resetCalendarToToday() {
    const now = new Date();
    calendarViewYear = now.getFullYear();
    calendarViewMonth = now.getMonth();
    activeReferenceDate = new Date(now);
    renderRealtimeCalendar();
    updateComplianceCards();
  }

  function changeCalendarMonth(offset) {
    calendarViewMonth += offset;
    if (calendarViewMonth < 0) {
      calendarViewMonth = 11;
      calendarViewYear -= 1;
    } else if (calendarViewMonth > 11) {
      calendarViewMonth = 0;
      calendarViewYear += 1;
    }
    renderRealtimeCalendar();
  }

  function toggleCalendarView() {
    const container = document.getElementById('realtimeCalendarContainer');
    const toggleBtn = document.getElementById('toggleCalendarBtn');
    const toggleText = document.getElementById('calendarToggleText');
    const toggleIcon = document.getElementById('calendarToggleIcon');
    if (!container || !toggleBtn) return;

    const willShow = container.hidden;
    container.hidden = !willShow;
    toggleBtn.setAttribute('aria-expanded', String(willShow));
    if (toggleText) toggleText.textContent = willShow ? 'Hide Calendar' : 'View Calendar';
    if (toggleIcon) toggleIcon.textContent = willShow ? 'expand_less' : 'expand_more';
  }

  function quickFillConsultation(practiceArea) {
    if (!practiceArea) return;
    const radio = document.querySelector(`input[name="practice_area"][value="${practiceArea}"]`);
    if (radio) {
      radio.checked = true;
      radio.dispatchEvent(new Event('change', { bubbles: true }));
    }
  }

  function buildComplianceCard(item, nextDue, urgency) {
    const card = document.createElement('article');
    card.id = `card-${item.id}`;
    card.className = 'compliance-card';
    card.dataset.category = urgency.category;

    const dueFormatted = nextDue.toLocaleDateString('en-IN', {
      day: 'numeric',
      month: 'short',
      year: 'numeric'
    });

    const topSection = document.createElement('div');

    // Status pill & days left
    const topRow = document.createElement('div');
    topRow.className = 'card-top-row';

    const pill = document.createElement('span');
    pill.className = `status-pill ${urgency.pillClass}`;
    const pillIcon = document.createElement('span');
    pillIcon.className = 'material-symbols-outlined';
    pillIcon.style.fontSize = '0.9rem';
    pillIcon.setAttribute('aria-hidden', 'true');
    pillIcon.textContent = urgency.iconName;
    const pillText = document.createElement('span');
    pillText.textContent = urgency.statusBadge;
    pill.append(pillIcon, pillText);

    const daysLabel = document.createElement('span');
    daysLabel.className = 'days-left-label';
    daysLabel.style.color = urgency.textColor;
    daysLabel.textContent = urgency.daysLeftText;

    topRow.append(pill, daysLabel);

    const dateHeading = document.createElement('div');
    dateHeading.className = 'compliance-date-heading';
    dateHeading.textContent = item.displayDate;

    const nextDueEl = document.createElement('div');
    nextDueEl.className = 'compliance-next-due';
    const calIcon = document.createElement('span');
    calIcon.className = 'material-symbols-outlined';
    calIcon.style.fontSize = '0.9rem';
    calIcon.style.color = 'var(--brand-gold-text)';
    calIcon.setAttribute('aria-hidden', 'true');
    calIcon.textContent = 'event';
    const nextDueStrong = document.createElement('strong');
    nextDueStrong.style.color = 'var(--text-primary)';
    nextDueStrong.textContent = dueFormatted;
    nextDueEl.append(calIcon, document.createTextNode('Next Due: '), nextDueStrong);

    const titleEl = document.createElement('h3');
    titleEl.className = 'compliance-title';
    titleEl.textContent = item.fixedTitle;

    const descEl = document.createElement('p');
    descEl.className = 'compliance-desc';
    descEl.textContent = item.desc;

    topSection.append(topRow, dateHeading, nextDueEl, titleEl, descEl);

    // Footer row
    const footerRow = document.createElement('div');
    footerRow.className = 'card-footer-row';

    const penaltySpan = document.createElement('span');
    penaltySpan.className = 'card-meta-tags';
    penaltySpan.textContent = item.penalty;

    const actionLink = document.createElement('a');
    actionLink.className = 'card-action-link';
    actionLink.href = '#consultation';
    actionLink.dataset.practiceSelect = item.practiceArea;
    actionLink.textContent = `${item.actionText} →`;

    footerRow.append(penaltySpan, actionLink);
    card.append(topSection, footerRow);

    return card;
  }

  function applyCurrentFilter() {
    const cards = document.querySelectorAll('.compliance-card');
    cards.forEach((card) => {
      const matches =
        activeFilterCategory === 'all' || card.dataset.category === activeFilterCategory;
      card.hidden = !matches;
    });
  }

  function updateComplianceCards() {
    const grid = document.getElementById('deadlinesGrid');
    if (!grid) return;

    const refDate = activeReferenceDate;
    const refFormatted = refDate.toLocaleDateString('en-IN', {
      weekday: 'short',
      day: 'numeric',
      month: 'short',
      year: 'numeric'
    });

    const radarDateLabel = document.getElementById('radarSelectedDateLabel');
    const today = new Date();
    const isRefToday = refDate.toDateString() === today.toDateString();
    if (radarDateLabel) {
      radarDateLabel.textContent = isRefToday
        ? `Viewing: Today, ${refFormatted}`
        : `Viewing: ${refFormatted} (Selected)`;
    }

    const qBadge = document.getElementById('radarQuarterBadge');
    if (qBadge) qBadge.textContent = getFiscalYearLabel(refDate);

    const computed = complianceItems.map((item) => {
      const nextDue = getNextDueDate(item, refDate);
      const urgency = calculateUrgency(nextDue, refDate);
      return { item, nextDue, urgency };
    });

    const criticalCount = computed.filter((c) => c.urgency.category === 'critical').length;
    const upcomingCount = computed.filter((c) => c.urgency.category === 'upcoming').length;
    const openCount = computed.filter((c) => c.urgency.category === 'open').length;
    const total = Math.max(computed.length, 1);

    const critCountEl = document.getElementById('radarCriticalCount');
    const upCountEl = document.getElementById('radarUpcomingCount');
    const openCountEl = document.getElementById('radarOpenCount');
    if (critCountEl) critCountEl.textContent = `${criticalCount} Pending`;
    if (upCountEl) upCountEl.textContent = `${upcomingCount} Approaching`;
    if (openCountEl) openCountEl.textContent = `${openCount} Open`;

    const critProg = document.getElementById('radarCriticalProgress');
    const upProg = document.getElementById('radarUpcomingProgress');
    const openProg = document.getElementById('radarOpenProgress');
    if (critProg) critProg.value = Math.round((criticalCount / total) * 100);
    if (upProg) upProg.value = Math.round((upcomingCount / total) * 100);
    if (openProg) openProg.value = Math.round((openCount / total) * 100);

    const fcAll = document.getElementById('filterCountAll');
    const fcCrit = document.getElementById('filterCountCritical');
    const fcUp = document.getElementById('filterCountUpcoming');
    const fcOpen = document.getElementById('filterCountOpen');
    if (fcAll) fcAll.textContent = `(${computed.length})`;
    if (fcCrit) fcCrit.textContent = `(${criticalCount})`;
    if (fcUp) fcUp.textContent = `(${upcomingCount})`;
    if (fcOpen) fcOpen.textContent = `(${openCount})`;

    const immediate = computed.toSorted((a, b) => a.urgency.daysLeft - b.urgency.daysLeft)[0];
    if (immediate) {
      const nextTitle = document.getElementById('radarNextDeadlineTitle');
      const nextTime = document.getElementById('radarNextDeadlineTime');
      const nextBtn = document.getElementById('radarNextActionBtn');
      if (nextTitle) nextTitle.textContent = immediate.item.fixedTitle;
      if (nextTime) {
        const dueFmt = immediate.nextDue.toLocaleDateString('en-IN', {
          day: 'numeric',
          month: 'short'
        });
        nextTime.textContent = `${dueFmt} • ${immediate.urgency.daysLeftText}`;
      }
      if (nextBtn) {
        nextBtn.dataset.practiceSelect = immediate.item.practiceArea;
      }
    }

    const cards = computed.map(({ item, nextDue, urgency }) =>
      buildComplianceCard(item, nextDue, urgency)
    );
    grid.replaceChildren(...cards);
    applyCurrentFilter();
  }

  function bindEventListeners() {
    const toggleBtn = document.getElementById('toggleCalendarBtn');
    const prevBtn = document.getElementById('calPrevBtn');
    const todayBtn = document.getElementById('calTodayBtn');
    const nextBtn = document.getElementById('calNextBtn');
    const calendarGrid = document.getElementById('calendarDaysGrid');
    const filterGroup = document.getElementById('deadlineFilters');

    if (toggleBtn) toggleBtn.addEventListener('click', toggleCalendarView);
    if (prevBtn) prevBtn.addEventListener('click', () => changeCalendarMonth(-1));
    if (todayBtn) todayBtn.addEventListener('click', resetCalendarToToday);
    if (nextBtn) nextBtn.addEventListener('click', () => changeCalendarMonth(1));

    if (calendarGrid) {
      calendarGrid.addEventListener('click', (event) => {
        const dayBtn = event.target.closest('button[data-cal-day]');
        if (!dayBtn) return;
        selectCalendarDate(
          Number(dayBtn.dataset.calYear),
          Number(dayBtn.dataset.calMonth),
          Number(dayBtn.dataset.calDay)
        );
      });
    }

    if (filterGroup) {
      filterGroup.addEventListener('click', (event) => {
        const btn = event.target.closest('button[data-filter]');
        if (!btn) return;
        activeFilterCategory = btn.dataset.filter || 'all';
        filterGroup.querySelectorAll('button[data-filter]').forEach((b) => {
          b.setAttribute('aria-pressed', String(b === btn));
        });
        applyCurrentFilter();
      });
    }

    // Delegate practice-area pre-selection across Services, Drawer, Footer, and Radar
    document.addEventListener('click', (event) => {
      const trigger = event.target.closest('[data-practice-select]');
      if (!trigger) return;
      quickFillConsultation(trigger.dataset.practiceSelect);
    });
  }

  function initComplianceEngine() {
    bindEventListeners();
    updateRealTimeClock();
    setInterval(updateRealTimeClock, 15000);
    renderRealtimeCalendar();
    updateComplianceCards();
  }

  window.setComplianceItems = function (items) {
    if (Array.isArray(items) && items.length > 0) {
      complianceItems = items;
      updateComplianceCards();
    }
  };
  window.quickFillConsultation = quickFillConsultation;

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', initComplianceEngine);
  } else {
    initComplianceEngine();
  }
})();
