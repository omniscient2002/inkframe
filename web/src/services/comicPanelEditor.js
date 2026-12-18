const cross = (a, b, c) => (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
const pointKey = ({ x, y }) => x + ',' + y;
const unique = (points) => [...new Map(points.map((point) => [pointKey(point), point])).values()];

export function panelVertices(panel) {
  return panel.outline || [
    { x: panel.left, y: panel.top }, { x: panel.right, y: panel.top },
    { x: panel.right, y: panel.bottom }, { x: panel.left, y: panel.bottom },
  ];
}

export function panelFromOutline(points) {
  if (!Array.isArray(points) || points.length < 3 || points.length > 24
    || points.some((point) => !point || !Number.isFinite(point.x) || !Number.isFinite(point.y)
      || point.x < 0 || point.x > 1 || point.y < 0 || point.y > 1)
    || unique(points).length !== points.length) return null;
  const xs = points.map(({x}) => x);
  const ys = points.map(({y}) => y);
  const result = { left: Math.min(...xs), top: Math.min(...ys), right: Math.max(...xs), bottom: Math.max(...ys), outline: points };
  const area = points.reduce((sum, a, index) => {
    const b = points[(index + 1) % points.length];
    return sum + a.x * b.y - b.x * a.y;
  }, 0);
  if (Math.abs(area) < 0.001 || result.right - result.left < 0.025 || result.bottom - result.top < 0.025) return null;
  for (let i = 0; i < points.length; i++) {
    const a = points[i];
    const b = points[(i + 1) % points.length];
    for (let j = i + 2; j < points.length; j++) {
      const end = (j + 1) % points.length;
      if (end === i) continue;
      const c = points[j];
      const d = points[end];
      const separated = (axis) => Math.max(a[axis], b[axis]) < Math.min(c[axis], d[axis])
        || Math.max(c[axis], d[axis]) < Math.min(a[axis], b[axis]);
      if (!separated('x') && !separated('y') && cross(a,b,c) * cross(a,b,d) <= 0 && cross(c,d,a) * cross(c,d,b) <= 0) return null;
    }
  }
  return result;
}

function contains(points, {x,y}) {
  let inside = false;
  let previous = points.at(-1);
  for (const vertex of points) {
    if ((vertex.y > y) !== (previous.y > y) && x < (previous.x - vertex.x) * (y - vertex.y) / (previous.y - vertex.y) + vertex.x) inside = !inside;
    previous = vertex;
  }
  return inside;
}

function splitPanel(panel, axis, rtl) {
  const points = panelVertices(panel);
  const directions = points.map((a,i) => cross(a, points[(i + 1) % points.length], points[(i + 2) % points.length]));
  if (directions.some((value) => value < 0) && directions.some((value) => value > 0)) return null;
  const mid = axis === 'x' ? (panel.left + panel.right) / 2 : (panel.top + panel.bottom) / 2;
  function clip(sign) {
    const result = [];
    let previous = points.at(-1);
    for (const current of points) {
      const inside = (current[axis] - mid) * sign >= 0;
      if (inside !== ((previous[axis] - mid) * sign >= 0)) {
        const fraction = (mid - previous[axis]) / (current[axis] - previous[axis]);
        result.push({ x: previous.x + fraction * (current.x - previous.x), y: previous.y + fraction * (current.y - previous.y), [axis]: mid });
      }
      if (inside) result.push(current);
      previous = current;
    }
    return panelFromOutline(unique(result));
  }
  const first = clip(-1);
  const second = clip(1);
  if (!first || !second) return null;
  return axis === 'x' && rtl ? [second, first] : [first, second];
}

function mergePanels(a, b) {
  const points = unique([...panelVertices(a), ...panelVertices(b)]).sort((p,q) => p.x - q.x || p.y - q.y);
  function half(ordered) {
    const hull = [];
    for (const point of ordered) {
      while (hull.length >= 2 && cross(hull.at(-2), hull.at(-1), point) <= 0) hull.pop();
      hull.push(point);
    }
    return hull.slice(0, -1);
  }
  return panelFromOutline([...half(points), ...half(points.reverse())]);
}

export function mountComicPanelEditor(root, image, existing, rtl, onFinish) {
  let panels = existing.map((panel) => panelFromOutline(panelVertices(panel))).filter(Boolean);
  let selected = -1;
  let draft = null;
  let drag = null;
  const history = [];
  const editor = document.createElement('section');
  editor.className = 'comic-editor';
  editor.setAttribute('aria-label','Edit panels');
  editor.innerHTML = `
    <header><h2>Edit panels</h2><button type="button" class="btn btn-secondary" data-action="cancel">Cancel</button></header>
    <p class="comic-editor-hint" aria-live="polite"></p>
    <div class="comic-editor-page"><canvas aria-label="Comic page with panel outlines"></canvas></div>
    <div class="comic-editor-actions">
      <button type="button" class="btn btn-secondary" data-action="add">Add</button>
      <button type="button" class="btn btn-secondary" data-action="undo">Undo</button>
      <label>Panel<select id="comic-editor-select" aria-label="Select panel"></select></label>
      <label>Tools<select id="comic-editor-tool" aria-label="Panel tools"><option value="">Choose tool</option>
        <option value="columns">Split into columns</option><option value="rows">Split into rows</option>
        <option value="earlier">Move earlier</option><option value="later">Move later</option>
        <option value="merge">Merge with next</option><option value="remove">Remove panel</option>
      </select></label>
      <button type="button" class="btn btn-secondary" data-action="reset">Reset auto</button>
      <button type="button" class="btn btn-primary" data-action="save">Save</button>
    </div>`;
  root.append(editor);
  const canvas = editor.querySelector('canvas');
  const scale = Math.min(1, 1200 / Math.max(image.width, image.height));
  canvas.width = Math.max(1, Math.round(image.width * scale));
  canvas.height = Math.max(1, Math.round(image.height * scale));
  const ctx = canvas.getContext('2d');
  const choose = editor.querySelector('#comic-editor-select');
  const tools = editor.querySelector('#comic-editor-tool');
  const hint = editor.querySelector('.comic-editor-hint');
  const button = (name) => editor.querySelector('[data-action="' + name + '"]');
  function checkpoint() {
    if (history.length === 24) history.shift();
    history.push({ panels: [...panels], selected });
  }
  function drawing(points, number, active, closed) {
    if (!points.length) return;
    const size = Math.max(2, canvas.width / 250);
    ctx.beginPath();
    points.forEach(({x,y}, index) => {
      if (index === 0) ctx.moveTo(x * canvas.width, y * canvas.height);
      else ctx.lineTo(x * canvas.width, y * canvas.height);
    });
    if (closed) ctx.closePath();
    ctx.strokeStyle = active ? '#ffd776' : '#8fd3ff';
    ctx.fillStyle = active ? '#ffd77644' : '#8fd3ff30';
    ctx.lineWidth = size;
    if (closed) ctx.fill();
    ctx.stroke();
    if (active) for (const {x,y} of points) {
      ctx.beginPath();
      ctx.arc(x * canvas.width, y * canvas.height, size * 1.8, 0, Math.PI * 2);
      ctx.fillStyle = '#ffd776';
      ctx.fill();
    }
    if (number) {
      ctx.fillStyle = '#111';
      ctx.font = 'bold ' + Math.max(16, Math.round(canvas.width / 35)) + 'px sans-serif';
      const x = points[0].x * canvas.width + 5;
      const y = points[0].y * canvas.height + 3;
      ctx.textBaseline = 'top';
      ctx.fillRect(x, y, ctx.measureText(number).width + 10, Math.max(21, canvas.width / 28));
      ctx.fillStyle = '#fff';
      ctx.fillText(number, x + 5, y + 2);
    }
  }

  function paint() {
    ctx.drawImage(image, 0, 0, canvas.width, canvas.height);
    panels.forEach((panel, index) => drawing(drag && selected === index ? drag.points : panelVertices(panel), index + 1, selected === index, true));
    if (draft) drawing(draft, null, true, false);
  }
  function refresh(message) {
    hint.textContent = message || (draft ? 'Trace at least three corners, then choose Done.' : selected >= 0
      ? 'Panel ' + (selected + 1) + ' of ' + panels.length + ' · Drag a corner to adjust.'
      : 'Tap a panel to select it, or add an outline.');
    choose.replaceChildren(new Option('No selection', '-1'), ...panels.map((_, i) => new Option('Panel ' + (i + 1), i)));
    choose.value = selected;
    choose.disabled = Boolean(draft);
    tools.disabled = Boolean(draft) || selected < 0;
    button('add').textContent = draft ? 'Done' : 'Add';
    button('undo').disabled = !draft && !history.length;
    button('save').disabled = Boolean(draft) || !panels.length;
    paint();
  }
  function close(value) {
    editor.remove();
    image.close();
    onFinish(value);
  }
  button('cancel').onclick = () => close(undefined);
  button('reset').onclick = () => close([]);
  button('save').onclick = () => close(panels);
  button('add').onclick = () => {
    if (!draft) {
      if (panels.length >= 24) { refresh('This page already has 24 panels.'); return; }
      draft = [];
      selected = -1;
    } else {
      const panel = panelFromOutline(draft);
      if (!panel) { refresh('Trace a larger outline with at least three corners and no crossed edges.'); return; }
      checkpoint();
      panels.push(panel);
      selected = panels.length - 1;
      draft = null;
    }
    refresh();
  };
  button('undo').onclick = () => {
    if (draft) { if (draft.length) draft.pop(); else draft = null; }
    else if (history.length) ({ panels, selected } = history.pop());
    refresh();
  };
  choose.onchange = () => { selected = Number(choose.value); refresh(); };
  tools.onchange = () => {
    const action = tools.value;
    tools.value = '';
    const panel = panels[selected];
    if (!panel || !action) return;
    let replacement;
    let remove = 1;
    if (action === 'columns' || action === 'rows') {
      if (panels.length >= 24) { refresh('This page already has 24 panels.'); return; }
      replacement = splitPanel(panel, action === 'columns' ? 'x' : 'y', rtl);
    } else if (action === 'merge') {
      const next = panels[selected + 1];
      const merged = next && mergePanels(panel, next);
      if (merged) { replacement = [merged]; remove = 2; }
    } else if (action === 'remove') replacement = [];
    else {
      const destination = selected + (action === 'earlier' ? -1 : 1);
      if (!panels[destination]) { refresh('The panel is already at the end of that direction.'); return; }
      checkpoint();
      [panels[selected], panels[destination]] = [panels[destination], panels[selected]];
      selected = destination;
      refresh();
      return;
    }
    if (!replacement) { refresh('These outlines cannot be changed with that tool.'); return; }
    checkpoint();
    panels.splice(selected, remove, ...replacement);
    selected = Math.min(selected, panels.length - 1);
    refresh();
  };

  function point(event) {
    const bounds = canvas.getBoundingClientRect();
    const clamp = (value) => Math.min(1, Math.max(0, value));
    return { x: clamp((event.clientX - bounds.left) / bounds.width), y: clamp((event.clientY - bounds.top) / bounds.height) };
  }
  canvas.onpointerdown = (event) => {
    if (event.button !== 0) return;
    const position = point(event);
    if (draft) {
      if (draft.length >= 24) { refresh('An outline can have up to 24 corners.'); return; }
      draft.push(position);
    } else {
      const current = panels[selected];
      const corners = current && panelVertices(current);
      const bounds = canvas.getBoundingClientRect();
      const corner = corners?.findIndex(({x,y}) => Math.hypot((x - position.x) * bounds.width, (y - position.y) * bounds.height) < 18) ?? -1;
      if (corner >= 0) {
        drag = { pointer: event.pointerId, corner, points: [...corners] };
        if (event.isTrusted) canvas.setPointerCapture(event.pointerId);
      } else selected = panels.findLastIndex((panel) => contains(panelVertices(panel), position));
    }
    refresh();
  };
  canvas.onpointermove = (event) => {
    if (drag?.pointer !== event.pointerId) return;
    drag.points[drag.corner] = point(event);
    paint();
  };
  canvas.onpointerup = (event) => {
    if (drag?.pointer !== event.pointerId) return;
    const panel = panelFromOutline(drag.points);
    drag = null;
    if (!panel) { refresh('Keep the outline large enough and avoid crossed edges.'); return; }
    checkpoint();
    panels[selected] = panel;
    refresh();
  };
  canvas.onpointercancel = () => { drag = null; refresh(); };
  editor.onkeydown = (event) => { if (event.key === 'Escape') { event.stopPropagation(); close(undefined); } };
  refresh();
  button('cancel').focus();
  return () => { editor.remove(); image.close(); };
}
