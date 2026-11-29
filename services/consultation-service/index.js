const express = require('express');
const router = express.Router();

// In-memory store for consultation inquiries & callbacks
const consultations = [];
const quickCallbacks = [];

const TARGET_WHATSAPP_PHONE = '918798478199';

const PRACTICE_AREAS = [
  { id: 'income_tax', label: 'Income Tax Advisory', code: 'IT' },
  { id: 'gst', label: 'GST & Indirect Tax', code: 'GST' },
  { id: 'accounting', label: 'Accounting & Payroll', code: 'ACC' },
  { id: 'audit', label: 'Statutory & Tax Audit', code: 'AUD' },
  { id: 'company_llp', label: 'ROC & Corporate Law', code: 'ROC' },
  { id: 'advisory', label: 'Strategic Business Advisory', code: 'ADV' }
];

const OFFICE_HUBS = [
  { id: 'guwahati', name: 'Guwahati Office (Assam)' },
  { id: 'naharlagun', name: 'Naharlagun Office (Arunachal Pradesh)' },
  { id: 'virtual', name: 'Virtual / Telephone Consultation' }
];

function sanitizeText(value, maxLength = 200) {
  if (typeof value !== 'string') return '';
  return value.replace(/[\u0000-\u001F\u007F<>]/g, '').trim().slice(0, maxLength);
}

// GET /api/consultations/practice-areas
router.get('/practice-areas', (req, res) => {
  res.json({
    success: true,
    practiceAreas: PRACTICE_AREAS,
    officeHubs: OFFICE_HUBS
  });
});

// POST /api/consultations/book
router.post('/book', (req, res) => {
  const clientName = sanitizeText(req.body.clientName, 100);
  const clientPhone = sanitizeText(req.body.clientPhone, 25);
  const practiceArea = sanitizeText(req.body.practiceArea, 80) || 'Income Tax Advisory';
  const office = sanitizeText(req.body.office, 80) || 'Guwahati Office (Assam)';
  const mode = sanitizeText(req.body.mode, 60) || 'In-Person at Office';
  const notes = sanitizeText(req.body.notes, 800);

  if (!clientName || clientName.length < 2 || !clientPhone || clientPhone.length < 8) {
    return res.status(400).json({
      success: false,
      error: 'Valid client name and contact phone are required.'
    });
  }

  const bookingId = `DBC-${new Date().getFullYear()}-${Math.floor(1000 + Math.random() * 9000)}`;
  const createdAt = new Date().toISOString();

  const lines = [
    '*New Consultation Request - D Bhattarai & Co*',
    '----------------------------------------',
    `*Booking Ref:* ${bookingId}`,
    `*Client / Entity:* ${clientName}`,
    `*Contact Phone:* ${clientPhone}`,
    `*Practice Area:* ${practiceArea}`,
    `*Preferred Office Hub:* ${office}`,
    `*Consultation Mode:* ${mode}`
  ];

  if (notes) {
    lines.push(`*Requirement Details:* ${notes}`);
  }

  lines.push(
    '----------------------------------------',
    'Hello D Bhattarai & Co, I would like to schedule a consultation with these details. Please confirm availability.'
  );

  const waUrl = new URL(`https://wa.me/${TARGET_WHATSAPP_PHONE}`);
  waUrl.searchParams.set('text', lines.join('\n'));
  const whatsappUrl = waUrl.toString();

  const consultationRecord = {
    bookingId,
    clientName,
    clientPhone,
    practiceArea,
    office,
    mode,
    notes,
    whatsappUrl,
    createdAt
  };

  consultations.unshift(consultationRecord);

  res.status(201).json({
    success: true,
    message: 'Consultation request registered successfully.',
    booking: consultationRecord
  });
});

// POST /api/consultations/quick-callback
router.post('/quick-callback', (req, res) => {
  const name = sanitizeText(req.body.name, 80);
  const phone = sanitizeText(req.body.phone, 25);
  const topic = sanitizeText(req.body.topic, 80) || 'General Inquiry';

  if (!name || name.length < 2 || !phone || phone.length < 8) {
    return res.status(400).json({
      success: false,
      error: 'Valid name and phone are required for callback.'
    });
  }

  const callbackRecord = {
    id: `CB-${Date.now()}`,
    name,
    phone,
    topic,
    isPriority: Boolean(req.body.isPriority),
    createdAt: new Date().toISOString(),
    status: 'queued'
  };

  quickCallbacks.unshift(callbackRecord);

  res.status(201).json({
    success: true,
    message: 'Priority callback queued. An associate will call you shortly.',
    callback: callbackRecord
  });
});

// GET /api/consultations/inquiries
router.get('/inquiries', (req, res) => {
  res.json({
    success: true,
    consultationsCount: consultations.length,
    callbacksCount: quickCallbacks.length,
    recentConsultations: consultations.slice(0, 10),
    recentCallbacks: quickCallbacks.slice(0, 10)
  });
});

module.exports = router;
