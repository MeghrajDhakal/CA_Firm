const express = require('express');
const router = express.Router();
const statutoryData = require('./statutory-data.json');

/**
 * Calculates next statutory due date relative to reference date.
 */
function getNextDueDate(item, refDate) {
  const year = refDate.getFullYear();
  const month = refDate.getMonth();
  const day = refDate.getDate();

  if (item.frequency === 'monthly') {
    let due = new Date(year, month, item.dueDay);
    if (day > item.dueDay) {
      due = new Date(year, month + 1, item.dueDay);
    }
    return due;
  }

  if (item.frequency === 'quarterly' && item.tranches) {
    const candidates = [];
    for (const t of item.tranches) {
      candidates.push(new Date(year, t.month, t.day));
      candidates.push(new Date(year + 1, t.month, t.day));
    }
    candidates.sort((a, b) => a - b);
    const refZero = new Date(year, month, day);
    return candidates.find(d => {
      const dZero = new Date(d.getFullYear(), d.getMonth(), d.getDate());
      return dZero >= refZero;
    }) || candidates[0];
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

/**
 * Categorizes urgency based on statutory filing margin.
 * Perfectly synchronized with client compliance engine.
 */
function calculateUrgency(dueDate, refDate) {
  const d1 = new Date(dueDate.getFullYear(), dueDate.getMonth(), dueDate.getDate());
  const d2 = new Date(refDate.getFullYear(), refDate.getMonth(), refDate.getDate());
  const daysLeft = Math.round((d1 - d2) / (1000 * 60 * 60 * 24));

  let category = '';
  let statusBadge = '';
  let daysLeftText = '';
  let urgencyLevel = '';

  if (daysLeft < 0) {
    category = 'critical';
    statusBadge = 'Overdue';
    daysLeftText = `Overdue by ${Math.abs(daysLeft)} Day${Math.abs(daysLeft) > 1 ? 's' : ''}`;
    urgencyLevel = 'Urgent Action Required';
  } else if (daysLeft === 0) {
    category = 'critical';
    statusBadge = 'Critical';
    daysLeftText = 'Due Today!';
    urgencyLevel = 'High Urgency (Due Today)';
  } else if (daysLeft === 1) {
    category = 'critical';
    statusBadge = 'Critical';
    daysLeftText = 'Due Tomorrow';
    urgencyLevel = 'High Urgency';
  } else if (daysLeft <= 7) {
    category = 'critical';
    statusBadge = 'Critical';
    daysLeftText = `Due in ${daysLeft} Days`;
    urgencyLevel = 'High Urgency';
  } else if (daysLeft <= 15) {
    category = 'upcoming';
    statusBadge = 'Upcoming';
    daysLeftText = `Due in ${daysLeft} Days`;
    urgencyLevel = 'Moderate Urgency';
  } else {
    category = 'open';
    statusBadge = 'Open Window';
    daysLeftText = `${daysLeft} Days Remaining`;
    urgencyLevel = 'Standard Filing Window';
  }

  return {
    daysLeft,
    category,
    statusBadge,
    daysLeftText,
    urgencyLevel
  };
}

// GET /api/compliance/rules
router.get('/rules', (req, res) => {
  res.json({
    success: true,
    rules: statutoryData.items,
    markers: statutoryData.statutoryMarkers
  });
});

// GET /api/compliance/deadlines
router.get('/deadlines', (req, res) => {
  const refDateStr = req.query.refDate;
  const refDate = refDateStr ? new Date(refDateStr) : new Date();

  const computed = statutoryData.items.map(item => {
    const nextDue = getNextDueDate(item, refDate);
    const urgency = calculateUrgency(nextDue, refDate);
    const dueFormatted = nextDue.toLocaleDateString('en-IN', {
      day: 'numeric',
      month: 'short',
      year: 'numeric'
    });

    return {
      ...item,
      computedDueDate: nextDue.toISOString(),
      dueFormatted,
      urgency
    };
  });

  res.json({
    success: true,
    referenceDate: refDate.toISOString(),
    deadlines: computed
  });
});

// GET /api/compliance/radar-summary
router.get('/radar-summary', (req, res) => {
  const refDateStr = req.query.refDate;
  const refDate = refDateStr ? new Date(refDateStr) : new Date();

  const computed = statutoryData.items.map(item => {
    const nextDue = getNextDueDate(item, refDate);
    const urgency = calculateUrgency(nextDue, refDate);
    return { item, nextDue, urgency };
  });

  const critical = computed.filter(c => c.urgency.category === 'critical');
  const upcoming = computed.filter(c => c.urgency.category === 'upcoming');
  const open = computed.filter(c => c.urgency.category === 'open');

  const sortedByDays = [...computed].sort((a, b) => a.urgency.daysLeft - b.urgency.daysLeft);
  const immediate = sortedByDays[0];

  const m = refDate.getMonth();
  const fiscalQuarter = (m >= 3 && m <= 5) ? 'Q1' : (m >= 6 && m <= 8) ? 'Q2' : (m >= 9 && m <= 11) ? 'Q3' : 'Q4';

  res.json({
    success: true,
    referenceDate: refDate.toISOString(),
    fiscalQuarter: `FY 2026-27 • ${fiscalQuarter}`,
    counts: {
      total: computed.length,
      critical: critical.length,
      upcoming: upcoming.length,
      open: open.length
    },
    immediateNext: {
      title: immediate.item.fixedTitle,
      dueFormatted: immediate.nextDue.toLocaleDateString('en-IN', { day: 'numeric', month: 'short' }),
      daysText: immediate.urgency.daysLeftText,
      category: immediate.urgency.category
    }
  });
});

// GET /api/compliance/calendar
router.get('/calendar', (req, res) => {
  const now = new Date();
  const year = parseInt(req.query.year, 10) || now.getFullYear();
  const month = req.query.month !== undefined ? parseInt(req.query.month, 10) : now.getMonth();

  const daysInMonth = new Date(year, month + 1, 0).getDate();
  const firstDayIndex = new Date(year, month, 1).getDay();
  const startDayOffset = (firstDayIndex + 6) % 7; // Monday=0 ... Sunday=6

  const days = [];
  for (let d = 1; d <= daysInMonth; d++) {
    const markers = [];
    if (d === 7) markers.push('TDS');
    if (d === 11) markers.push('GSTR1');
    if (d === 15 && [2, 5, 8, 11].includes(month)) markers.push('ADV_TAX');
    if (d === 15) markers.push('PF_ESI');
    if (d === 20) markers.push('GSTR3B');
    if (d === 30 || d === 31) markers.push('MCA');

    days.push({ day: d, markers });
  }

  res.json({
    success: true,
    year,
    month,
    daysInMonth,
    startDayOffset,
    days
  });
});

module.exports = router;
