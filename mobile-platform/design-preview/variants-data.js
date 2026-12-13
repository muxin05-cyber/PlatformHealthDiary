/* ──────────────────────────────────────────────────────────────
   Общие данные и отрисовка для превью фона HealthDiary.
   Геометрия листа и порядок слоёв повторяют AppBackground.kt:
     вертикальный градиент → три радиальных «света» → листья.
   Параметры, которые есть в Kotlin: цвета градиента, цвет/альфа
   листа, размытие (доля ширины листа), форма листа, жилки.
   Координаты и размеры — в долях экрана, как LeafSpec.
   ────────────────────────────────────────────────────────────── */

const L = (x, y, w, h, rot, a) => ({ x, y, w, h, rot, a });
const S = (x0, y0, cx, cy, x1, y1, width, alpha) => ({ x0, y0, cx, cy, x1, y1, width, alpha });

const VARIANTS = [
  {
    id: 'mint',
    name: 'Мята и роса',
    note: 'свежий холод, листья читаются',
    stops: ['#FAFDFA', '#E9F4EC', '#CFE4D6'],
    orbs: [
      { x: .10, y: .02, r: .60, c: '255,255,255', a: .26 },
      { x: .95, y: .08, r: .62, c: '140,198,164', a: .14 },
      { x: .97, y: 1.02, r: .95, c: '104,168,126', a: .17 }
    ],
    leafColor: '#4A8563',
    blur: 0.012,
    shape: 'pointed',
    veins: 'soft',
    stems: [S(-0.02,1.04,0.10,0.90,0.26,0.66,3.0,0.34),S(1.02,-0.02,0.92,0.10,0.80,0.24,2.6,0.30),S(1.04,0.76,0.98,0.60,0.86,0.50,2.2,0.24),S(0.02,0.04,0.06,0.14,0.16,0.22,2.0,0.20)],
    leaves: [
      L(-0.10, 1.02, 0.54, 0.23, -30, 0.40),
      L(-0.12, 0.60, 0.36, 0.15, -62, 0.30),
      L(-0.03, 0.10, 0.26, 0.11, -18, 0.24),
      L(1.02, -0.01, 0.50, 0.21, 150, 0.38),
      L(1.08, 0.34, 0.32, 0.13, 112, 0.28),
      L(1.05, 0.68, 0.24, 0.10, 94, 0.22),
      L(0.86, 1.02, 0.38, 0.16, -146, 0.34),
      L(0.44, 1.04, 0.26, 0.11, -6, 0.24),
      L(0.27, -0.06, 0.22, 0.09, 16, 0.20),
      L(0.62, 0.95, 0.18, 0.08, 38, 0.16)
    ]
  },
  {
    id: 'sand',
    name: 'Тёплый песок',
    note: 'уютно, без зелёной мути',
    stops: ['#FDFAF2', '#FAF0DA', '#F1DDB6'],
    orbs: [
      { x: .12, y: .03, r: .62, c: '255,252,240', a: .30 },
      { x: .94, y: .08, r: .60, c: '222,196,148', a: .11 },
      { x: .97, y: 1.02, r: .95, c: '146,164,96', a: .14 }
    ],
    leafColor: '#698C42',
    blur: 0.020,
    shape: 'broad',
    veins: 'soft',
    stems: [S(-0.02,1.04,0.08,0.92,0.24,0.70,3.2,0.30),S(1.02,0.00,0.94,0.14,0.82,0.30,2.8,0.26),S(1.02,0.78,0.96,0.62,0.86,0.52,2.2,0.20),S(0.02,0.06,0.08,0.16,0.18,0.24,2.0,0.18)],
    leaves: [
      L(-0.08, 1.02, 0.54, 0.24, -34, 0.30),
      L(-0.10, 0.70, 0.34, 0.15, -70, 0.25),
      L(-0.02, 0.10, 0.24, 0.11, -24, 0.20),
      L(1.02, 0.02, 0.48, 0.22, 150, 0.28),
      L(1.06, 0.42, 0.32, 0.14, 108, 0.23),
      L(0.93, 1.00, 0.34, 0.15, -150, 0.27),
      L(0.42, 1.04, 0.24, 0.11, -6, 0.20),
      L(0.60, -0.05, 0.22, 0.10, 22, 0.18),
      L(0.87, 0.58, 0.16, 0.07, 48, 0.14)
    ]
  },
  {
    id: 'euc',
    name: 'Эвкалипт',
    note: 'прохладный, мягкие «водяные» пятна',
    stops: ['#F7FBFA', '#EAF2F1', '#DAE8E4'],
    orbs: [
      { x: .14, y: .03, r: .62, c: '255,255,255', a: .28 },
      { x: .95, y: .10, r: .62, c: '124,178,172', a: .15 },
      { x: .95, y: 1.03, r: .95, c: '86,150,144', a: .17 }
    ],
    leafColor: '#2F7A74',
    blur: 0.034,
    shape: 'long',
    veins: 'none',
    stems: [S(-0.04,1.04,0.12,0.96,0.30,0.80,3.4,0.26),S(1.04,-0.02,0.90,0.16,0.74,0.34,3.0,0.24),S(0.02,0.02,0.10,0.14,0.22,0.28,2.4,0.18)],
    leaves: [
      L(-0.12, 1.03, 0.66, 0.17, -26, 0.24),
      L(-0.10, 0.78, 0.48, 0.13, -54, 0.20),
      L(-0.04, 0.26, 0.36, 0.10, -82, 0.16),
      L(1.04, -0.01, 0.62, 0.16, 146, 0.23),
      L(1.04, 0.50, 0.42, 0.11, 104, 0.19),
      L(0.96, 1.00, 0.46, 0.12, -152, 0.21),
      L(0.50, 1.05, 0.36, 0.10, -8, 0.17),
      L(0.30, -0.06, 0.32, 0.09, 14, 0.15)
    ]
  },
  {
    id: 'herb',
    name: 'Гербарий',
    note: 'рисунок поверх цвета',
    stops: ['#FCFAF5', '#F8F2E6', '#F2E8D4'],
    orbs: [
      { x: .12, y: .03, r: .62, c: '255,253,246', a: .28 },
      { x: .94, y: .08, r: .60, c: '205,198,164', a: .09 },
      { x: .97, y: 1.02, r: .95, c: '166,178,132', a: .12 }
    ],
    leafColor: '#578759',
    blur: 0.003,
    shape: 'broad',
    veins: 'line',
    strokeWidth: 1.6,
    strokeAlpha: 0.62,
    fillAlpha: 0.10,
    stems: [S(-0.02,1.04,0.10,0.92,0.26,0.70,1.3,0.30),S(1.02,0.00,0.94,0.16,0.82,0.32,1.3,0.26)],
    leaves: [
      L(-0.04, 1.02, 0.50, 0.22, -34, 1.0),
      L(-0.02, 0.66, 0.34, 0.15, -62, 0.9),
      L(-0.01, 0.20, 0.24, 0.11, -26, 0.8),
      L(0.97, 0.00, 0.46, 0.21, 148, 0.95),
      L(1.00, 0.40, 0.30, 0.13, 104, 0.82),
      L(0.90, 0.98, 0.34, 0.15, -146, 0.9),
      L(0.44, 1.02, 0.24, 0.11, -6, 0.78),
      L(0.30, -0.02, 0.20, 0.09, 18, 0.68),
      L(0.80, 0.66, 0.17, 0.08, 50, 0.55)
    ]
  },
  {
    id: 'terra',
    name: 'Терракота и шалфей',
    note: 'тепло, «забота», акцент',
    stops: ['#FDF7F2', '#F9EBE0', '#F2DDD0'],
    orbs: [
      { x: .12, y: .03, r: .62, c: '255,251,245', a: .30 },
      { x: .94, y: .09, r: .62, c: '230,166,138', a: .13 },
      { x: .96, y: 1.02, r: .95, c: '146,178,148', a: .14 }
    ],
    leafColor: '#4F8167',
    blur: 0.016,
    shape: 'oval',
    veins: 'soft',
    stems: [S(-0.02,1.04,0.10,0.92,0.26,0.70,3.2,0.28),S(1.02,0.00,0.94,0.16,0.82,0.32,2.8,0.24),S(1.02,0.78,0.96,0.62,0.86,0.52,2.4,0.20)],
    leaves: [
      L(-0.08, 1.02, 0.50, 0.24, -32, 0.28),
      L(-0.10, 0.72, 0.34, 0.16, -66, 0.23),
      L(-0.02, 0.16, 0.23, 0.11, -24, 0.18),
      L(1.02, 0.02, 0.46, 0.22, 148, 0.27),
      L(1.06, 0.44, 0.30, 0.14, 106, 0.22),
      L(0.94, 0.99, 0.34, 0.17, -148, 0.26),
      L(0.45, 1.04, 0.23, 0.11, -6, 0.18)
    ],
    accentLeaves: [
      L(1.04, 0.68, 0.20, 0.10, 96, 0.17),
      L(0.70, 1.05, 0.19, 0.10, -18, 0.15)
    ],
    accentColor: '#B87A5D'
  }
];

/* ── контрольные точки листа (те же безье, что в AppBackground.kt) ── */
function leafControls(shape, w, h) {
  if (shape === 'pointed') return [
    [0.06 * w, -0.62 * h], [0.42 * w, -1.04 * h], [w, -h],
    [0.77 * w, -0.60 * h], [0.36 * w, -0.18 * h], [0, 0]
  ];
  if (shape === 'long') return [
    [0.02 * w, -0.50 * h], [0.56 * w, -0.98 * h], [w, -h],
    [0.64 * w, -0.50 * h], [0.28 * w, -0.14 * h], [0, 0]
  ];
  if (shape === 'linear') return [
    [0.02 * w, -0.42 * h], [0.50 * w, -0.92 * h], [w, -h],
    [0.62 * w, -0.52 * h], [0.30 * w, -0.20 * h], [0, 0]
  ];
  if (shape === 'cordate') return [
    [0.04 * w, -0.10 * h], [0.02 * w, -0.60 * h], [0.34 * w, -0.86 * h],
    [0.62 * w, -1.02 * h], [0.88 * w, -1.00 * h], [w, -h],
    [0.86 * w, -0.68 * h], [0.58 * w, -0.44 * h], [0.34 * w, -0.26 * h],
    [0.16 * w, -0.14 * h], [0.04 * w, -0.04 * h], [0, 0]
  ];
  if (shape === 'oval') return [
    [0.05 * w, -0.66 * h], [0.42 * w, -1.02 * h], [0.72 * w, -0.82 * h],
    [0.98 * w, -0.62 * h], [0.98 * w, -0.26 * h], [0.74 * w, -0.12 * h],
    [0.46 * w, 0.03 * h], [0.16 * w, -0.02 * h], [0, 0]
  ];
  return [
    [0.10 * w, -0.55 * h], [0.55 * w, -0.95 * h], [w, -h],
    [0.70 * w, -0.55 * h], [0.35 * w, -0.18 * h], [0, 0]
  ];
}

/* зубчатый край: точки идут по контуру миндаля, отклоняясь наружу-внутрь */
function serratedPoints(w, h) {
  const pts = [];
  const cx = w * 0.5, cy = -h * 0.5;
  const step = (p0, p1, p2, p3, n, dir) => {
    for (let i = 1; i <= n; i++) {
      const t = i / n, u = 1 - t;
      const x = u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0];
      const y = u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1];
      let ox = x - cx, oy = y - cy;
      const len = Math.hypot(ox, oy) || 1;
      ox /= len; oy /= len;
      const s = (i % 2 === 0 ? 1 : -1) * w * 0.022 * dir;
      pts.push([x + ox * s, y + oy * s]);
    }
  };
  step([0, 0], [0.10 * w, -0.55 * h], [0.55 * w, -0.95 * h], [w, -h], 20, 1);
  step([w, -h], [0.70 * w, -0.55 * h], [0.35 * w, -0.18 * h], [0, 0], 20, 1);
  return pts;
}

function leafPath(w, h, shape) {
  if (shape === 'serrated') {
    const pts = serratedPoints(w, h);
    const p = new Path2D();
    p.moveTo(pts[0][0], pts[0][1]);
    for (let i = 1; i < pts.length; i++) p.lineTo(pts[i][0], pts[i][1]);
    p.closePath();
    return p;
  }
  const c = leafControls(shape, w, h);
  const p = new Path2D();
  p.moveTo(0, 0);
  for (let i = 0; i < c.length; i += 3) p.bezierCurveTo(c[i][0], c[i][1], c[i + 1][0], c[i + 1][1], c[i + 2][0], c[i + 2][1]);
  p.closePath();
  return p;
}

function midribPath(w, h) {
  const p = new Path2D();
  p.moveTo(0, 0);
  p.bezierCurveTo(0.35 * w, -0.28 * h, 0.68 * w, -0.62 * h, w, -h);
  return p;
}

function bezPoint(t, w, h) {
  const p0 = [0, 0], p1 = [0.35 * w, -0.28 * h], p2 = [0.68 * w, -0.62 * h], p3 = [w, -h];
  const u = 1 - t;
  return [
    u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
    u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1]
  ];
}

/* полигон контура — для проверки, что жилка остаётся внутри листа */
function leafPolygon(w, h, shape) {
  if (shape === 'serrated') return serratedPoints(w, h);
  const c = leafControls(shape, w, h);
  const pts = [[0, 0]];
  const curve = (p0, p1, p2, p3, n) => {
    for (let i = 1; i <= n; i++) {
      const t = i / n, u = 1 - t;
      pts.push([
        u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
        u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1]
      ]);
    }
  };
  for (let i = 0; i < c.length; i += 3) {
    const start = i === 0 ? [0, 0] : c[i - 1];
    curve(start, c[i], c[i + 1], c[i + 2], 14);
  }
  return pts;
}

function inPolygon(pts, x, y) {
  let inside = false;
  for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) {
    const xi = pts[i][0], yi = pts[i][1], xj = pts[j][0], yj = pts[j][1];
    if ((yi > y) !== (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

function drawLeaf(ctx, spec, v, W, H) {
  const w = spec.w * W, h = spec.h * H;

  ctx.save();
  ctx.translate(spec.x * W, spec.y * H);
  ctx.rotate(spec.rot * Math.PI / 180);

  const blurPx = v.blur > 0 ? Math.max(1.5, w * v.blur) : 0.4;
  ctx.filter = `blur(${blurPx.toFixed(2)}px)`;

  const body = leafPath(w, h, v.shape);
  const rib = midribPath(w, h);

  if (v.fillAlpha) {
    ctx.fillStyle = v.leafColor;
    ctx.globalAlpha = spec.a * v.fillAlpha;
    ctx.fill(body);
  }

  if (v.veins === 'line') {
    const poly = leafPolygon(w, h, v.shape);
    ctx.strokeStyle = v.leafColor;
    ctx.lineJoin = 'round';
    ctx.lineCap = 'round';

    ctx.globalAlpha = spec.a * v.strokeAlpha;
    ctx.lineWidth = v.strokeWidth;
    ctx.stroke(body);

    /*
     * Второй контур со сдвигом — «гравюра»: линия читается как
     * двойная обводка, рисунок становится плотнее без заливки.
     */
    if (v.doubleOutline) {
      ctx.save();
      ctx.translate(1.8, -1.4);
      ctx.globalAlpha = spec.a * v.strokeAlpha * 0.4;
      ctx.lineWidth = v.strokeWidth * 0.7;
      ctx.stroke(body);
      ctx.restore();
    }

    ctx.lineWidth = v.strokeWidth * 0.75;
    ctx.stroke(rib);

    ctx.globalAlpha = spec.a * v.strokeAlpha * 0.7;
    ctx.lineWidth = v.strokeWidth * 0.45;
    if (v.laterals !== false) [0.24, 0.40, 0.56, 0.72].forEach(t => {
      const [px, py] = bezPoint(t, w, h);
      const [qx, qy] = bezPoint(t + 0.02, w, h);
      let tx = qx - px, ty = qy - py;
      const tl = Math.hypot(tx, ty) || 1;
      tx /= tl; ty /= tl;
      const nx = -ty, ny = tx;
      [1, -1].forEach(side => {
        // насколько далеко можно уйти вбок, не выходя из контура
        let len = 0;
        for (let s = 2; s < w * 0.6; s += 2) {
          if (!inPolygon(poly, px + nx * side * s, py + ny * side * s)) break;
          len = s;
        }
        if (len < 3) return;
        const ex = px + nx * side * len * 0.86;
        const ey = py + ny * side * len * 0.86;
        ctx.beginPath();
        ctx.moveTo(px, py);
        ctx.quadraticCurveTo(px + nx * side * len * 0.55, py + ny * side * len * 0.55 + ty * len * 0.18, ex, ey);
        ctx.stroke();
      });
    });
  } else if (v.veins === 'soft') {
    ctx.fillStyle = v.leafColor;
    ctx.globalAlpha = spec.a;
    ctx.fill(body);

    ctx.strokeStyle = v.leafColor;
    ctx.lineWidth = 1.4;
    ctx.globalAlpha = spec.a * 0.45;
    ctx.filter = `blur(${(blurPx * 0.4).toFixed(2)}px)`;
    ctx.stroke(rib);
  } else {
    ctx.fillStyle = v.leafColor;
    ctx.globalAlpha = spec.a;
    ctx.fill(body);
  }

  ctx.restore();
}

function drawStem(ctx, st, v, W, H) {
  ctx.save();
  const blurPx = v.blur > 0 ? Math.max(1.5, st.width * W * v.blur) : 0.5;
  ctx.filter = `blur(${blurPx.toFixed(2)}px)`;
  ctx.strokeStyle = v.leafColor;
  ctx.globalAlpha = st.alpha;
  ctx.lineWidth = st.width;
  ctx.lineCap = 'round';
  ctx.beginPath();
  ctx.moveTo(st.x0 * W, st.y0 * H);
  ctx.quadraticCurveTo(st.cx * W, st.cy * H, st.x1 * W, st.y1 * H);
  ctx.stroke();
  ctx.restore();
}

function drawBackground(canvas, v) {
  const dpr = 2;
  const W = canvas.clientWidth, H = canvas.clientHeight;
  canvas.width = Math.round(W * dpr);
  canvas.height = Math.round(H * dpr);

  const ctx = canvas.getContext('2d');
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.clearRect(0, 0, W, H);

  const g = ctx.createLinearGradient(0, 0, 0, H);
  g.addColorStop(0, v.stops[0]);
  g.addColorStop(0.55, v.stops[1]);
  g.addColorStop(1, v.stops[2]);
  ctx.fillStyle = g;
  ctx.fillRect(0, 0, W, H);

  v.orbs.forEach(o => {
    const cx = o.x * W, cy = o.y * H, r = o.r * W;
    const rg = ctx.createRadialGradient(cx, cy, 0, cx, cy, r);
    rg.addColorStop(0, `rgba(${o.c},${o.a})`);
    rg.addColorStop(1, `rgba(${o.c},0)`);
    ctx.fillStyle = rg;
    ctx.beginPath();
    ctx.arc(cx, cy, r, 0, Math.PI * 2);
    ctx.fill();
  });

  (v.stems || []).forEach(st => drawStem(ctx, st, v, W, H));
  v.leaves.forEach(spec => drawLeaf(ctx, spec, v, W, H));

  if (v.accentLeaves) {
    const av = Object.assign({}, v, { leafColor: v.accentColor });
    v.accentLeaves.forEach(spec => drawLeaf(ctx, spec, av, W, H));
  }
}
