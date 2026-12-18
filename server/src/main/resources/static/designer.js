(function () {
	const $ = function (id) {
		return document.getElementById(id);
	};

	const labelTypes = [
		{code: 'box', name: 'Box label'},
		{code: 'pallet', name: 'Pallet label'}
	];
	const labelFields = {
		box: ['Product name', 'Prod ID', 'Prod #', 'Net weight', 'Net wt. lbs', 'Weight', 'Pack date', 'Use by', 'Use by date', 'Sell by', 'Sell by date', 'Lot', 'Box serial', 'GTIN', 'Establishment', 'Distributed by', 'Barcode', '2D barcode'],
		pallet: ['SSCC', 'Product name', 'Prod ID', 'Prod #', 'Boxes', 'Net weight', 'Net wt. lbs', 'Weight', 'Gross weight', 'Pack date', 'Use by', 'Use by date', 'Sell by', 'Sell by date', 'Lot', 'GTIN', 'Establishment', 'Distributed by', 'Barcode', '2D barcode']
	};
	let labelSizes = [];
	const labelTextSizes = [
		{code: 'S', name: 'Small', cqw: 3.4},
		{code: 'M', name: 'Medium', cqw: 4.4},
		{code: 'L', name: 'Large', cqw: 6.2},
		{code: 'XL', name: 'Extra large', cqw: 8.5}
	];
	const pointSizes = [6, 7, 8, 9, 10, 11, 12, 14, 16, 18, 20, 22, 24, 26, 28, 36, 48, 72];
	const preferredSize = {box: '4 × 3 in', pallet: '4 × 6 in'};
	const backgrounds = [
		{name: 'White', value: ''},
		{name: 'Black', value: '#111111'}
	];
	const canvas = $('canvas');

	let labels = [];
	let products = [];
	let plants = [];
	let existing = null;
	let draft = null;
	let productScope = 'all';
	let plantScope = 'all';
	let selected = null;
	let initial = '';
	let editingCustom = null;
	let values = {};
	let customValues = {};
	let imageUrls = {};
	let valuesRequest = 0;
	let valuesTimer = null;

	function esc(value) {
		return String(value == null ? '' : value)
			.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
			.replace(/"/g, '&quot;').replace(/'/g, '&#39;');
	}

	async function api(method, path, body, headers) {
		const controller = new AbortController();
		const timer = setTimeout(function () {
			controller.abort();
		}, 10000);
		try {
			const res = await fetch(path, {
				method: method,
				headers: Object.assign(body ? {'Content-Type': 'application/json'} : {}, headers || {}),
				body: body ? JSON.stringify(body) : undefined,
				signal: controller.signal
			});
			const text = await res.text();
			const data = text ? JSON.parse(text) : null;
			if (!res.ok) {
				const failure = new Error((data && data.error) || method + ' ' + path + ' failed (' + res.status + ')');
				failure.status = res.status;
				throw failure;
			}
			return data;
		} catch (error) {
			if (error.name === 'AbortError') {
				throw new Error(method + ' ' + path + ' timed out after 10s');
			}
			throw error;
		} finally {
			clearTimeout(timer);
		}
	}

	function toast(message) {
		const el = document.createElement('div');
		el.className = 'alert-success mock-toast';
		el.textContent = message;
		document.querySelector('.toast-region').appendChild(el);
		window.setTimeout(function () {
			el.remove();
		}, 3500);
	}

	let lastFocus = null;

	function openModal(overlay) {
		lastFocus = document.activeElement;
		overlay.hidden = false;
		const first = overlay.querySelector('input, select, textarea, button');
		if (first) {
			first.focus();
		}
	}

	function closeModal(overlay) {
		overlay.hidden = true;
		if (lastFocus && lastFocus.isConnected) {
			lastFocus.focus();
		}
	}

	function wireModal(overlay) {
		const close = function () {
			closeModal(overlay);
		};
		overlay.addEventListener('click', function (e) {
			if (e.target === overlay) {
				close();
			}
		});
		overlay.addEventListener('keydown', function (e) {
			if (e.key === 'Escape') {
				close();
			}
		});
		overlay.querySelectorAll('[data-modal-close]').forEach(function (btn) {
			btn.addEventListener('click', close);
		});
	}

	function typeName(code) {
		return labelTypes.find(function (t) {
			return t.code === code;
		}).name;
	}

	function product(epn) {
		return products.find(function (p) {
			return p.epn === epn;
		}) || null;
	}

	function plant(code) {
		return plants.find(function (p) {
			return p.code === code;
		}) || null;
	}

	function codes(scope) {
		return scope === 'all' || !scope ? [] : scope;
	}


	function productsCell(l) {
		const list = codes(l.products);
		if (!list.length) {
			return '<span class="muted">All products</span>';
		}
		const names = list.slice(0, 2).map(function (epn) {
			const p = product(epn);
			return epn + ' ' + (p ? p.description : '');
		});
		const more = list.length > 2 ? ' and ' + (list.length - 2) + ' more' : '';
		return '<strong>' + list.length + (list.length === 1 ? ' product' : ' products') + '</strong>' +
			'<span class="link-summary">' + esc(names.join(', ') + more) + '</span>';
	}

	function plantsCell(l) {
		const list = codes(l.plants);
		if (!list.length) {
			return '<span class="muted">All UPs</span>';
		}
		return list.map(function (code) {
			const p = plant(code);
			return '<span class="up-chip">' + esc(p ? p.name : code) + '</span>';
		}).join('');
	}

	function renderList() {
		const q = $('search').value.trim().toLowerCase();
		const type = $('type-filter').value;
		const list = labels.filter(function (l) {
			const text = [l.id, l.name].concat(codes(l.products)).join(' ').toLowerCase();
			return (!q || text.indexOf(q) > -1) && (!type || l.type === type);
		});
		$('rows').innerHTML = list.length ? list.map(function (l) {
			const custom = (l.customFields || []).length;
			return '<tr>' +
				'<td><strong>' + esc(l.name) + '</strong><span class="link-summary"><span class="mono">' + esc(l.id) + '</span>' +
				(custom ? ' · ' + custom + (custom === 1 ? ' custom field' : ' custom fields') : '') + '</span></td>' +
				'<td><span class="badge badge-plain badge-' + l.type + '">' + esc(typeName(l.type)) + '</span></td>' +
				'<td class="nowrap">' + esc(l.size) + '</td>' +
				'<td>' + productsCell(l) + '</td>' +
				'<td>' + plantsCell(l) + '</td>' +
				'<td class="center"><div class="row-actions">' +
				'<button type="button" class="btn-primary btn-action" data-edit="' + esc(l.id) + '">Edit</button>' +
				'<button type="button" class="btn-secondary btn-action" data-duplicate="' + esc(l.id) + '">Duplicate</button>' +
				'</div></td></tr>';
		}).join('') : '<tr><td colspan="6" class="empty-row">No labels found.</td></tr>';
	}

	async function loadLabels() {
		labels = await api('GET', '/labels');
		renderList();
	}

	let currentHash = location.hash;

	function setRoute(hash) {
		const url = hash ? hash : location.pathname;
		currentHash = hash;
		if ((location.hash || '') === (hash || '')) {
			return;
		}
		if (location.hash && hash) {
			history.replaceState(null, '', url);
		} else {
			history.pushState(null, '', url);
		}
	}

	function showList() {
		setRoute('');
		$('edit-view').hidden = true;
		$('list-view').hidden = false;
		existing = null;
		draft = null;
		document.title = 'Labeling · Labels';
		renderList();
	}

	function nextLabelId(type) {
		const prefix = type === 'pallet' ? 'PL' : 'BX';
		const max = labels.reduce(function (m, l) {
			return l.id.indexOf(prefix) === 0 ? Math.max(m, Number(l.id.slice(2)) || 0) : m;
		}, 0);
		return prefix + String(max + 1).padStart(2, '0');
	}


	function kind(field) {
		return field === 'Barcode' ? 'bar' : field === '2D barcode' ? 'dm' : field.indexOf('image:') === 0 ? 'img' : 'text';
	}

	function dmSvg(text) {
		const n = 24;
		let seed = 0;
		for (let k = 0; k < text.length; k++) {
			seed = (seed * 31 + text.charCodeAt(k)) >>> 0;
		}
		const rand = function () {
			seed = (seed * 1103515245 + 12345) >>> 0;
			return (seed >>> 16) & 1;
		};
		let cells = '';
		for (let r = 0; r < n; r++) {
			for (let c = 0; c < n; c++) {
				const on = c === 0 || r === n - 1 || (r === 0 ? c % 2 === 0 : c === n - 1 ? r % 2 === 1 : rand());
				if (on) {
					cells += 'M' + c + ' ' + r + 'h1v1h-1z';
				}
			}
		}
		return '<svg viewBox="-1 -1 ' + (n + 2) + ' ' + (n + 2) + '" shape-rendering="crispEdges" aria-hidden="true">' +
			'<rect x="-1" y="-1" width="' + (n + 2) + '" height="' + (n + 2) + '" fill="#fff"/><path fill="#111" d="' + cells + '"/></svg>';
	}

	function defaultSize(type) {
		return labelSizes.indexOf(preferredSize[type]) > -1 ? preferredSize[type] : labelSizes[0];
	}

	function starterLayout() {
		return [{field: 'Barcode', x: 8, y: 78, w: 84, h: 17, size: 'M', bold: false}];
	}

	function textColor(bg) {
		if (!bg) {
			return '';
		}
		const n = parseInt(bg.slice(1), 16);
		const lum = 0.299 * (n >> 16) + 0.587 * (n >> 8 & 255) + 0.114 * (n & 255);
		return lum < 140 ? '#ffffff' : '#111111';
	}

	function customOf(field) {
		return field.indexOf('custom:') === 0 ? draft.customFields.find(function (c) {
			return 'custom:' + c.id === field;
		}) || null : null;
	}

	function imageOf(field) {
		return field.indexOf('image:') === 0 ? draft.images.find(function (i) {
			return 'image:' + i.id === field;
		}) : null;
	}

	function imageUrl(image) {
		if (!imageUrls[image.id]) {
			const c = document.createElement('canvas');
			c.width = image.width;
			c.height = image.height;
			const ctx = c.getContext('2d');
			const px = ctx.createImageData(image.width, image.height);
			const bits = atob(image.bits);
			const rowBytes = (image.width + 7) >> 3;
			for (let y = 0; y < image.height; y++) {
				for (let x = 0; x < image.width; x++) {
					const black = bits.charCodeAt(y * rowBytes + (x >> 3)) >> (7 - x % 8) & 1;
					const at = (y * image.width + x) * 4;
					px.data[at] = px.data[at + 1] = px.data[at + 2] = black ? 17 : 255;
					px.data[at + 3] = 255;
				}
			}
			ctx.putImageData(px, 0, 0);
			imageUrls[image.id] = c.toDataURL('image/png');
		}
		return imageUrls[image.id];
	}

	function fieldName(field) {
		const c = customOf(field) || imageOf(field);
		return c ? c.name : field;
	}

	function options(list, value) {
		return list.map(function (v) {
			return '<option' + (v === value ? ' selected' : '') + '>' + esc(v) + '</option>';
		}).join('');
	}

	function item(field) {
		return draft.layout.find(function (i) {
			return i.field === field;
		}) || null;
	}

	// A named size follows the label width; a number is a point size, 72 to the inch.
	// Label size in printer dots, across and down the design as drawn upright. Each station sets its printer's dpi;
	// this only changes how barcodes snap to whole dots in the preview.
	function labelDots() {
		const dpi = Number($('preview-dpi').value);
		const dims = draft.size.split(' × ').map(parseFloat);
		if (draft.direction === 'vertical') {
			dims.reverse();
		}
		return [Math.round(dims[0] * dpi), Math.round(dims[1] * dpi)];
	}

	// Same sums as the station's LabelRenderer: bars are whole dots wide, centred in the box.
	function printedBars(i) {
		const data = (values.Barcode || '').replace(/[()]/g, '');
		const digits = (data.match(/[0-9]/g) || []).length;
		const modules = (Math.floor((digits + 1) / 2) + data.length - digits + 3) * 11 + 13;
		const box = Math.round(i.w / 100 * labelDots()[0]);
		let module = 1;
		for (let m = 4; m >= 1; m--) {
			if (modules * m <= box) {
				module = m;
				break;
			}
		}
		return Math.min(100, modules * module / box * 100);
	}

	const MATRIX_SIZES = [[10, 3], [12, 5], [14, 8], [16, 12], [18, 18], [20, 22], [22, 30], [24, 36], [26, 44], [32, 62],
		[36, 86], [40, 114], [44, 144], [48, 174], [52, 204]];

	// The 2D code prints as whole squares of whole dots, so it is often a little smaller than its box.
	function printedMatrix(i) {
		const data = values['2D barcode'] || '';
		let codewords = 0;
		for (let n = 0; n < data.length; codewords++) {
			const pair = n + 1 < data.length && (data[n] === '_' || /[0-9]/.test(data[n]) && /[0-9]/.test(data[n + 1]));
			n += pair ? 2 : 1;
		}
		const size = MATRIX_SIZES.find(function (s) { return s[1] >= codewords; }) || MATRIX_SIZES[MATRIX_SIZES.length - 1];
		const dots = labelDots();
		const side = Math.min(Math.round(i.w / 100 * dots[0]), dots[0] - Math.round(i.x / 100 * dots[0]),
			dots[1] - Math.round(i.y / 100 * dots[1]));
		const square = Math.min(Math.floor(side / size[0]), 20);
		return square < 1 ? i.w : size[0] * square / dots[0] * 100;
	}

	// The printer has no bold font: it prints the text twice, 2 dots apart, so the designer does the same.
	function boldStyle() {
		const shift = 2 / labelDots()[0] * 100 + 'cqw';
		return 'text-shadow:' + shift + ' 0 0 currentColor;padding-right:' + shift + ';';
	}

	// The printer's black box reaches 0.2em past the text sideways and 0.1em above and below.
	function padShadow(bg) {
		return [[-0.2, -0.1], [0.2, -0.1], [-0.2, 0.1], [0.2, 0.1]].map(function (o) {
			return o[0] + 'em ' + o[1] + 'em 0 ' + bg;
		}).join(',');
	}

	function cqw(code) {
		const named = labelTextSizes.find(function (s) {
			return s.code === code;
		});
		if (named) {
			return named.cqw;
		}
		const dims = draft.size.split(' × ').map(parseFloat);
		return Number(code) / 72 / dims[draft.direction === 'vertical' ? 1 : 0] * 100;
	}

	function sizeOptions(current) {
		const points = pointSizes.indexOf(Number(current)) > -1 || !Number(current) ? pointSizes
			: pointSizes.concat(Number(current)).sort(function (a, b) { return a - b; });
		return '<optgroup label="Points">' + points.map(function (n) {
			return '<option value="' + n + '"' + (String(n) === current ? ' selected' : '') + '>' + n + '</option>';
		}).join('') + '</optgroup><optgroup label="Follows the label width">' + labelTextSizes.map(function (s) {
			return '<option value="' + s.code + '"' + (s.code === current ? ' selected' : '') + '>' + esc(s.name) + '</option>';
		}).join('') + '</optgroup>';
	}

	function clamp(n, lo, hi) {
		return Math.min(hi, Math.max(lo, n));
	}

	function setHeading() {
		$('crumb').textContent = existing ? existing.id : 'New label';
		$('title').textContent = existing ? existing.name : 'New label';
		document.title = 'Labeling · ' + (existing ? existing.name : 'New label');
		$('subtitle').textContent = existing ? existing.id + ' · ' + typeName(existing.type) + ', ' + existing.size
			: 'Design a box or pallet label, place each item where it should print, and choose the products and UPs that use it.';
	}

	function renderTypes() {
		$('type-choice').innerHTML = labelTypes.map(function (t) {
			const hint = t.code === 'box' ? 'Printed for every box weighed at the scale.' : 'Printed when a pallet is closed.';
			return '<label class="type-option"><input type="radio" name="type" value="' + t.code + '"' +
				(draft.type === t.code ? ' checked' : '') + (existing ? ' disabled' : '') + '>' +
				'<span><strong>' + esc(t.name) + '</strong><small>' + hint + '</small></span></label>';
		}).join('');
	}

	function renderFields() {
		$('fields').innerHTML = labelFields[draft.type].map(function (f) {
			return '<label class="checkbox-label"><input type="checkbox" value="' + esc(f) + '"' +
				(item(f) ? ' checked' : '') + '> ' + esc(f) + '</label>';
		}).join('');
	}

	function productCount() {
		$('product-meta').textContent = draft.products.length + (draft.products.length === 1 ? ' product selected' : ' products selected');
	}

	function plantCount() {
		$('plant-meta').textContent = draft.plants.length + (draft.plants.length === 1 ? ' UP selected' : ' UPs selected');
	}

	function renderProductList() {
		const q = $('product-search').value.trim().toLowerCase();
		const list = products.filter(function (p) {
			return !q || (p.epn + ' ' + p.description).toLowerCase().indexOf(q) > -1;
		});
		$('product-list').innerHTML = list.length ? list.map(function (p) {
			return '<label><input type="checkbox" value="' + esc(p.epn) + '"' +
				(draft.products.indexOf(p.epn) > -1 ? ' checked' : '') + '>' +
				'<span class="mono">' + esc(p.epn) + '</span><span>' + esc(p.description) + '</span></label>';
		}).join('') : '<p class="muted" style="padding:0.6rem 0.7rem;margin:0">No products found.</p>';
		productCount();
	}

	function renderPlants() {
		const q = $('plant-search').value.trim().toLowerCase();
		const list = plants.filter(function (p) {
			return !q || (p.code + ' ' + p.name).toLowerCase().indexOf(q) > -1;
		});
		$('plant-list').innerHTML = list.length ? list.map(function (p) {
			return '<label><input type="checkbox" value="' + esc(p.code) + '"' +
				(draft.plants.indexOf(p.code) > -1 ? ' checked' : '') + '>' +
				'<span>' + esc(p.name) + '</span><span class="muted">' + esc(p.establishment) + '</span></label>';
		}).join('') : '<p class="muted" style="padding:0.6rem 0.7rem;margin:0">No UPs found.</p>';
		plantCount();
	}

	function renderScopes() {
		document.querySelector('input[name="product-scope"][value="' + productScope + '"]').checked = true;
		document.querySelector('input[name="plant-scope"][value="' + plantScope + '"]').checked = true;
		$('product-picker').hidden = productScope !== 'selected';
		$('plant-picker').hidden = plantScope !== 'selected';
	}

	function previewChoices() {
		const productSel = $('preview-product');
		const plantSel = $('preview-plant');
		const keepProduct = productSel.value;
		const keepPlant = plantSel.value;
		const linkedProducts = productScope === 'selected' && draft.products.length
			? draft.products.map(product).filter(Boolean)
			: products;
		const linkedPlants = plantScope === 'selected' && draft.plants.length
			? plants.filter(function (p) {
				return draft.plants.indexOf(p.code) > -1;
			})
			: plants;
		productSel.innerHTML = linkedProducts.map(function (p) {
			return '<option value="' + esc(p.epn) + '">' + esc(p.epn + ' · ' + p.description) + '</option>';
		}).join('');
		plantSel.innerHTML = linkedPlants.map(function (p) {
			return '<option value="' + esc(p.code) + '">' + esc(p.name) + '</option>';
		}).join('');
		if (linkedProducts.some(function (p) { return p.epn === keepProduct; })) {
			productSel.value = keepProduct;
		}
		if (linkedPlants.some(function (p) { return p.code === keepPlant; })) {
			plantSel.value = keepPlant;
		}
	}

	function fitFrame() {
		const dims = draft.size.split(' × ').map(parseFloat);
		if (draft.direction === 'vertical') {
			dims.reverse();
		}
		const aspect = dims[1] / dims[0];
		const frameAspect = turned() ? 1 / aspect : aspect;
		const avail = Math.max(200, $('stage').clientWidth - 32);
		const maxHeight = 460;
		let fw = Math.min(frameAspect > 1 ? 300 : 420, avail);
		fw = Math.min(fw, maxHeight / frameAspect);
		const fh = fw * frameAspect;
		canvas.style.width = (turned() ? fh : fw) + 'px';
		canvas.style.height = (turned() ? fw : fh) + 'px';
		// the station prints a vertical label a quarter turn clockwise, so show it the way it leaves the printer
		canvas.style.transform = turned() ? 'translate(-50%, -50%) rotate(90deg)' : '';
		$('frame').style.width = fw + 'px';
		$('frame').style.height = fh + 'px';
		// .checkbox-label forces display with !important
		$('as-printed-label').style.setProperty('display', draft.direction === 'vertical' ? 'inline-flex' : 'none', 'important');
	}

	function turned() {
		return draft.direction === 'vertical' && $('as-printed').checked;
	}

	// Screen movement to movement on the upright label.
	function toLabel(dx, dy) {
		return turned() ? [dy, -dx] : [dx, dy];
	}

	// Turns the item about its top left corner, then slides it back so that corner of its outline stays at left/top.
	function turnStyle(i) {
		const slide = {90: 'rotate(90deg) translateY(-100%)', 180: 'rotate(180deg) translate(-100%,-100%)', 270: 'rotate(270deg) translateX(-100%)'}[i.rotation];
		return slide ? 'transform-origin:0 0;transform:' + slide + ';' : '';
	}

	function outline(el) {
		const c = canvas.getBoundingClientRect();
		const r = el.getBoundingClientRect();
		if (turned()) {
			return {l: r.top - c.top, t: c.right - r.right, r: r.bottom - c.top, b: c.right - r.left, w: r.height, h: r.width};
		}
		return {l: r.left - c.left, t: r.top - c.top, r: r.right - c.left, b: r.bottom - c.top, w: r.width, h: r.height};
	}

	function drawCanvas() {
		fitFrame();
		canvas.innerHTML = draft.layout.length ? draft.layout.map(function (i) {
			const k = kind(i.field);
			const text = values[i.field] || '';
			const style = 'left:' + i.x + '%;top:' + i.y + '%;' + (k === 'bar'
				? 'width:' + i.w + '%;height:' + i.h + '%;'
				: k === 'dm' ? 'width:' + printedMatrix(i) + '%;'
				: k === 'img' ? 'width:' + i.w + '%;'
					: 'font-size:' + cqw(i.size) + 'cqw;' + (i.bold ? boldStyle() : '')) +
				(k === 'text' && i.bg ? 'background-color:' + i.bg + ';color:' + textColor(i.bg) + ';box-shadow:' + padShadow(i.bg) + ';' : '') + turnStyle(i);
			const body = k === 'bar'
				? '<div class="lc-bars" style="width:' + printedBars(i) + '%;margin:0 auto"></div><div class="lc-bars-text">' + esc(values.Barcode || '') + '</div>'
				: k === 'dm' ? dmSvg(values['2D barcode'] || '')
					: k === 'img' ? '<img src="' + imageUrl(imageOf(i.field)) + '" alt="" draggable="false">'
					: text ? esc(text) : '<span class="lc-placeholder">' + esc(fieldName(i.field)) + '</span>';
			return '<div class="lc-item' + (k === 'dm' || k === 'img' ? ' lc-dm' : '') + (i.field === selected ? ' selected' : '') + '" tabindex="0" role="button" ' +
				(k === 'dm' ? 'title="' + esc(values['2D barcode'] || '') + '" ' : '') +
				'aria-label="' + esc(fieldName(i.field)) + ', left ' + i.x + '%, top ' + i.y + '%" data-field="' + esc(i.field) + '" style="' + style + '">' + body + '</div>';
		}).join('') : '<div class="lc-empty">Tick items under Information on label to add them.</div>';
		clipOverflow();
		flagOverlaps();
	}

	function renderProps() {
		const i = selected ? item(selected) : null;
		$('item-props').hidden = !i;
		$('no-selection').hidden = Boolean(i);
		if (!i) {
			return;
		}
		const k = kind(i.field);
		$('item-title').textContent = fieldName(i.field);
		$('item-x').value = i.x;
		$('item-y').value = i.y;
		$('item-size').innerHTML = sizeOptions(i.size);
		$('item-bold').checked = i.bold;
		$('item-rotation').value = i.rotation || 0;
		$('item-w').value = i.w || '';
		$('item-h').value = i.h || '';
		$('item-bg').innerHTML = backgrounds.map(function (b) {
			return '<button type="button" class="bg-swatch" data-bg="' + b.value + '"' +
				' aria-pressed="' + ((i.bg || '') === b.value) + '"><span style="background-color:' + (b.value || '#ffffff') + '"></span>' + b.name + '</button>';
		}).join('');
		document.querySelectorAll('[data-text-only]').forEach(function (el) {
			el.hidden = k !== 'text';
		});
		document.querySelectorAll('[data-bar-only]').forEach(function (el) {
			el.hidden = k !== 'bar';
		});
		document.querySelectorAll('[data-code-only]').forEach(function (el) {
			el.hidden = k === 'text';
		});
	}

	function redraw() {
		drawCanvas();
		renderProps();
	}

	function select(field, focus) {
		selected = field;
		redraw();
		if (focus) {
			const el = canvas.querySelector('[data-field="' + CSS.escape(field) + '"]');
			if (el) {
				el.focus();
			}
		}
	}

	// The printer cuts text at the label edge to one line, so the canvas clips instead of wrapping.
	function clipOverflow() {
		canvas.querySelectorAll('.lc-item').forEach(function (el) {
			const i = item(el.dataset.field);
			const room = (i.rotation || 0) % 180 ? canvas.clientHeight * (100 - i.y) / 100 : canvas.clientWidth * (100 - i.x) / 100;
			if (kind(i.field) === 'text' && el.offsetWidth > room) {
				el.classList.add('clip');
				el.style.maxWidth = room + 'px';
			}
		});
	}

	function flagOverlaps() {
		const boxes = Array.prototype.map.call(canvas.querySelectorAll('.lc-item'), function (el) {
			return Object.assign({field: el.dataset.field}, outline(el));
		});
		const pairs = [];
		boxes.forEach(function (a, n) {
			boxes.slice(n + 1).forEach(function (b) {
				if (a.l < b.r - 2 && b.l < a.r - 2 && a.t < b.b - 2 && b.t < a.b - 2) {
					pairs.push(fieldName(a.field) + ' and ' + fieldName(b.field));
				}
			});
		});
		const warn = $('overlap-warning');
		warn.hidden = !pairs.length;
		warn.textContent = pairs.length ? 'With this product, ' + pairs.join(', ') + ' overlap. Move them apart or reduce the text size.' : '';
	}

	function autoArrange() {
		let y = 3;
		const bar = item('Barcode');
		draft.layout.forEach(function (i) {
			if (kind(i.field) !== 'text') {
				return;
			}
			i.x = 5;
			i.y = 0;
		});
		drawCanvas();
		draft.layout.forEach(function (i) {
			if (kind(i.field) !== 'text') {
				return;
			}
			i.y = Math.round(y);
			y += itemBox(i.field).h + 1;
		});
		if (bar) {
			bar.x = Math.round((100 - bar.w) / 2);
			bar.y = Math.max(Math.ceil(y + 1), 100 - bar.h - 4);
			if (bar.y + bar.h > 100) {
				bar.h = Math.max(5, Math.floor(100 - bar.y - 2));
			}
		}
		redraw();
	}

	function itemBox(field) {
		const el = canvas.querySelector('[data-field="' + CSS.escape(field) + '"]');
		if (!el) {
			return {w: 0, h: 0};
		}
		el.classList.remove('clip');
		el.style.maxWidth = '';
		const o = outline(el);
		const box = {w: Math.min(100, o.w / canvas.clientWidth * 100), h: Math.min(100, o.h / canvas.clientHeight * 100)};
		clipOverflow();
		return box;
	}

	function place(i, x, y) {
		const box = itemBox(i.field);
		i.x = clamp(Math.round(x), 0, Math.max(0, Math.floor(100 - box.w)));
		i.y = clamp(Math.round(y), 0, Math.max(0, Math.floor(100 - box.h)));
	}

	function freeSpot() {
		const taken = draft.layout.map(function (i) {
			const box = itemBox(i.field);
			return [i.y, i.y + box.h];
		});
		for (let y = 4; y < 90; y += 2) {
			if (taken.every(function (t) { return y + 7 <= t[0] || y >= t[1]; })) {
				return y;
			}
		}
		return 4;
	}

	function addItem(field) {
		const k = kind(field);
		const fresh = k === 'bar'
			? {field: field, x: 8, y: 78, w: 84, h: 17, size: 'M', bold: false}
			: k === 'dm' ? {field: field, x: 74, y: 4, w: 22, size: 'M', bold: false}
				: k === 'img' ? {field: field, x: 5, y: 5, w: 20, size: 'M', bold: false}
				: {field: field, x: 5, y: freeSpot(), size: '12', bold: false};
		const order = labelFields[draft.type];
		const rank = function (f) {
			const n = order.indexOf(f);
			return n > -1 ? n : order.length;
		};
		draft.layout.push(fresh);
		draft.layout.sort(function (a, b) {
			return rank(a.field) - rank(b.field);
		});
		select(field);
	}

	function renderImages() {
		$('image-table').hidden = !draft.images.length;
		$('image-rows').innerHTML = draft.images.map(function (i) {
			return '<tr><td><strong>' + esc(i.name) + '</strong></td>' +
				'<td class="num">' + i.width + ' × ' + i.height + '</td>' +
				'<td class="center"><div class="row-actions">' +
				'<button type="button" class="btn-delete btn-action" data-image-remove="' + esc(i.id) + '">Remove</button>' +
				'</div></td></tr>';
		}).join('');
	}

	function removeImage(id) {
		const field = 'image:' + id;
		draft.images = draft.images.filter(function (i) {
			return i.id !== id;
		});
		draft.layout = draft.layout.filter(function (i) {
			return i.field !== field;
		});
		if (selected === field) {
			selected = null;
		}
		delete imageUrls[id];
		renderImages();
		redraw();
	}

	function addImage(file) {
		const img = new Image();
		const url = URL.createObjectURL(file);
		img.onerror = function () {
			URL.revokeObjectURL(url);
			toast('That file is not a picture the browser can read.');
		};
		img.onload = function () {
			URL.revokeObjectURL(url);
			const scale = Math.min(1, 600 / Math.max(img.naturalWidth, img.naturalHeight));
			const w = Math.max(8, Math.round(img.naturalWidth * scale));
			const h = Math.max(8, Math.round(img.naturalHeight * scale));
			const c = document.createElement('canvas');
			c.width = w;
			c.height = h;
			const ctx = c.getContext('2d');
			ctx.fillStyle = '#ffffff';
			ctx.fillRect(0, 0, w, h);
			ctx.drawImage(img, 0, 0, w, h);
			const px = ctx.getImageData(0, 0, w, h).data;
			const rowBytes = (w + 7) >> 3;
			const bytes = new Uint8Array(rowBytes * h);
			for (let y = 0; y < h; y++) {
				for (let x = 0; x < w; x++) {
					const at = (y * w + x) * 4;
					if (0.299 * px[at] + 0.587 * px[at + 1] + 0.114 * px[at + 2] < 128) {
						bytes[y * rowBytes + (x >> 3)] |= 0x80 >> x % 8;
					}
				}
			}
			let bin = '';
			bytes.forEach(function (b) {
				bin += String.fromCharCode(b);
			});
			const max = draft.images.reduce(function (m, i) {
				return Math.max(m, Number(i.id.slice(2)));
			}, 0);
			const image = {
				id: 'IM' + (max + 1), name: file.name.replace(/\.[^.]+$/, '').slice(0, 30) || 'Image',
				width: w, height: h, bits: btoa(bin)
			};
			draft.images.push(image);
			renderImages();
			addItem('image:' + image.id);
		};
		img.src = url;
	}

	function renderCustom() {
		$('custom-section').hidden = draft.type !== 'pallet';
		$('custom-table').hidden = !draft.customFields.length;
		$('custom-rows').innerHTML = draft.customFields.map(function (c) {
			return '<tr><td><strong>' + esc(c.name) + '</strong>' + (c.prompt && !c.defaultValue ? '<span class="link-summary">' + esc(c.prompt) + '</span>' : '') + '</td>' +
				'<td class="num">' + c.maxLength + '</td>' +
				'<td>' + (c.showName !== false ? 'Yes' : 'No') + '</td>' +
				'<td>' + (c.defaultValue ? 'Always <strong>' + esc(c.defaultValue) + '</strong>' : '<span class="muted">Asked at workstation</span>') + '</td>' +
				'<td class="center"><div class="row-actions">' +
				'<button type="button" class="btn-primary btn-action" data-cf-edit="' + esc(c.id) + '">Edit</button>' +
				'<button type="button" class="btn-delete btn-action" data-cf-remove="' + esc(c.id) + '">Remove</button>' +
				'</div></td></tr>';
		}).join('');
		renderCustomInputs();
	}

	function maxLength() {
		return clamp(Math.round(Number($('cf-max').value) || 20), 1, 40);
	}

	function syncSample() {
		const max = maxLength();
		['cf-sample', 'cf-default'].forEach(function (id) {
			$(id).maxLength = max;
			if ($(id).value.length > max) {
				$(id).value = $(id).value.slice(0, max);
			}
		});
		const fixed = $('cf-default').value.trim() !== '';
		$('cf-ask-fields').hidden = fixed;
		$('cf-default-hint').textContent = (fixed
			? 'Printed on every pallet. The workstation does not ask the operator. '
			: 'Leave empty to have the workstation ask the operator, who must fill it in before closing the pallet. ') +
			$('cf-default').value.length + ' of ' + max + ' characters.';
		$('cf-sample-hint').textContent = 'Only used to preview the layout. ' + $('cf-sample').value.length + ' of ' + max + ' characters.';
	}

	function openCustom(id) {
		const c = id ? draft.customFields.find(function (x) { return x.id === id; }) : null;
		editingCustom = c;
		$('custom-title').textContent = c ? 'Edit custom field' : 'Add custom field';
		$('cf-name').value = c ? c.name : '';
		$('cf-prompt').value = c ? c.prompt || '' : '';
		$('cf-max').value = c ? c.maxLength : 20;
		$('cf-sample').value = c ? c.sample || '' : 'PO-448120';
		$('cf-default').value = c ? c.defaultValue || '' : '';
		$('cf-show-name').checked = c ? c.showName !== false : true;
		syncSample();
		$('cf-name-error').hidden = true;
		openModal($('custom-modal'));
		$('cf-name').focus();
	}

	function removeCustom(id) {
		draft.customFields = draft.customFields.filter(function (c) {
			return c.id !== id;
		});
		const field = 'custom:' + id;
		draft.layout = draft.layout.filter(function (i) {
			return i.field !== field;
		});
		if (selected === field) {
			selected = null;
		}
		delete customValues[id];
		renderCustom();
		redraw();
		refreshValues();
	}

	function removeItem(field) {
		if (customOf(field)) {
			removeCustom(customOf(field).id);
			return;
		}
		if (imageOf(field)) {
			removeImage(imageOf(field).id);
			return;
		}
		draft.layout = draft.layout.filter(function (i) {
			return i.field !== field;
		});
		if (selected === field) {
			selected = null;
		}
		renderFields();
		redraw();
	}

	function renderAll() {
		previewChoices();
		redraw();
		refreshValues();
	}

	function snapshot() {
		return {
			name: draft.name.trim(), type: draft.type, size: draft.size, direction: draft.direction,
			layout: JSON.parse(JSON.stringify(draft.layout)),
			customFields: draft.type === 'pallet' ? JSON.parse(JSON.stringify(draft.customFields)) : [],
			images: JSON.parse(JSON.stringify(draft.images)),
			products: productScope === 'selected' ? draft.products.slice() : 'all',
			plants: plantScope === 'selected' ? draft.plants.slice() : 'all'
		};
	}

	function dirty() {
		return draft !== null && JSON.stringify(snapshot()) !== initial;
	}

	function openEditor(label, copy) {
		existing = copy ? null : label;
		const source = label ? JSON.parse(JSON.stringify(label)) : {
			name: '', type: 'box', size: defaultSize('box'), layout: starterLayout(), customFields: [], products: 'all', plants: 'all'
		};
		draft = {
			name: copy ? (source.name + ' copy').slice(0, 60) : source.name,
			type: source.type, size: source.size, direction: source.direction || 'horizontal', layout: source.layout,
			customFields: source.customFields || [],
			images: source.images || [],
			products: codes(source.products).slice(),
			plants: codes(source.plants).slice()
		};
		productScope = source.products === 'all' ? 'all' : 'selected';
		plantScope = source.plants === 'all' ? 'all' : 'selected';
		selected = null;
		customValues = {};
		imageUrls = {};
		values = {};
		initial = copy ? '' : JSON.stringify(snapshot());
		$('list-view').hidden = true;
		$('edit-view').hidden = false;
		$('form-error').hidden = true;
		$('size').innerHTML = options(labelSizes.indexOf(draft.size) > -1 ? labelSizes : labelSizes.concat(draft.size), draft.size);
		$('direction').value = draft.direction;
		$('name').value = draft.name;
		$('delete').hidden = !existing;
		$('product-search').value = '';
		$('plant-search').value = '';
		setHeading();
		renderTypes();
		renderFields();
		renderCustom();
		renderImages();
		renderProductList();
		renderPlants();
		renderScopes();
		renderAll();
		setRoute(existing ? '#' + encodeURIComponent(existing.id) : '#new');
		window.scrollTo(0, 0);
	}

	function route() {
		const id = decodeURIComponent(location.hash.slice(1));
		const label = labels.find(function (l) { return l.id === id; });
		if (id === 'new') {
			openEditor(null, false);
		} else if (label) {
			openEditor(label, false);
		} else {
			showList();
		}
	}

	function confirmDiscard() {
		return !dirty() || window.confirm('Discard your changes to this label?');
	}


	function previewInputs() {
		return {
			netWeightLb: $('weight').value.trim(),
			lot: $('lot').value.trim(),
			serial: $('serial').value.trim(),
			custom: Object.assign({}, customValues)
		};
	}

	function draftLabel() {
		return Object.assign({id: existing ? existing.id : null}, snapshot());
	}

	function refreshValues() {
		clearTimeout(valuesTimer);
		valuesTimer = setTimeout(loadValues, 120);
	}

	async function loadValues() {
		if (!draft || !$('preview-product').value || !$('preview-plant').value) {
			return;
		}
		const request = ++valuesRequest;
		try {
			const inputs = previewInputs();
			draft.customFields.forEach(function (c) {
				if (!inputs.custom[c.id]) {
					inputs.custom[c.id] = c.sample || '';
				}
			});
			const result = await api('POST', '/labels/preview', Object.assign({
				label: draftLabel(), epn: $('preview-product').value, upCode: $('preview-plant').value
			}, inputs));
			if (request !== valuesRequest || !draft) {
				return;
			}
			values = result.values;
			drawCanvas();
			renderWeightNote(result.warnings);
		} catch (error) {
			if (request === valuesRequest) {
				renderWeightNote([error.message]);
			}
		}
	}

	function renderWeightNote(warnings) {
		const all = warnings || [];
		const weight = all.filter(function (w) {
			return /weight/i.test(w);
		}).join(' ');
		$('weight').title = weight;
		$('weight').classList.toggle('uses-target', /target/.test(weight));
		$('weight-note').textContent = all.join(' ');
	}


	function renderCustomInputs() {
		const fields = draft.type === 'pallet' ? draft.customFields : [];
		fields.forEach(function (c) {
			if (!(c.id in customValues)) {
				customValues[c.id] = c.defaultValue || '';
			}
		});
		$('custom-inputs').innerHTML = fields.map(function (c) {
			return '<label class="filter-field"><span>' + esc(c.name) + '</span>' +
				'<input class="filter-select" data-custom="' + esc(c.id) + '" maxlength="' + c.maxLength + '" autocomplete="off"' +
				' value="' + esc(customValues[c.id]) + '" placeholder="' + esc(c.sample || c.prompt || '') + '" style="width:10rem"></label>';
		}).join('');
	}



	$('type-filter').insertAdjacentHTML('beforeend', labelTypes.map(function (t) {
		return '<option value="' + t.code + '">' + esc(t.name) + '</option>';
	}).join(''));
	$('search').addEventListener('input', renderList);
	$('type-filter').addEventListener('change', renderList);
	$('new-label').addEventListener('click', function () {
		openEditor(null, false);
	});
	$('rows').addEventListener('click', function (e) {
		const id = e.target.dataset.edit || e.target.dataset.duplicate;
		const label = labels.find(function (l) {
			return l.id === id;
		});
		if (label) {
			openEditor(label, Boolean(e.target.dataset.duplicate));
		}
	});

	$('type-choice').addEventListener('change', function (e) {
		draft.type = e.target.value;
		draft.size = defaultSize(draft.type);
		draft.layout = starterLayout();
		draft.customFields = [];
		draft.images = [];
		selected = null;
		$('size').value = draft.size;
		renderFields();
		renderCustom();
		renderImages();
		redraw();
		refreshValues();
	});
	$('name').addEventListener('input', function () {
		draft.name = $('name').value;
	});
	$('size').addEventListener('change', function () {
		draft.size = $('size').value;
		redraw();
	});
	window.addEventListener('resize', function () {
		if (draft) {
			fitFrame();
		}
	});
	$('fields').addEventListener('change', function (e) {
		if (e.target.checked) {
			addItem(e.target.value);
		} else {
			removeItem(e.target.value);
		}
	});
	$('reset-layout').addEventListener('click', autoArrange);
	$('as-printed').addEventListener('change', redraw);
	$('preview-dpi').value = localStorage.getItem('labelPreviewDpi') || '300';
	$('preview-dpi').addEventListener('change', function () {
		localStorage.setItem('labelPreviewDpi', $('preview-dpi').value);
		redraw();
	});
	$('show-grid').addEventListener('change', function () {
		canvas.classList.toggle('show-grid', $('show-grid').checked);
	});

	let drag = null;
	canvas.addEventListener('pointerdown', function (e) {
		const el = e.target.closest('.lc-item');
		if (!el) {
			select(null);
			return;
		}
		e.preventDefault();
		const i = item(el.dataset.field);
		select(i.field, true);
		const target = canvas.querySelector('[data-field="' + CSS.escape(i.field) + '"]');
		target.classList.add('dragging');
		target.setPointerCapture(e.pointerId);
		drag = {i: i, el: target, sx: e.clientX, sy: e.clientY, x: i.x, y: i.y};
	});
	canvas.addEventListener('pointermove', function (e) {
		if (!drag) {
			return;
		}
		const d = toLabel(e.clientX - drag.sx, e.clientY - drag.sy);
		place(drag.i, drag.x + d[0] / canvas.clientWidth * 100, drag.y + d[1] / canvas.clientHeight * 100);
		drag.el.style.left = drag.i.x + '%';
		drag.el.style.top = drag.i.y + '%';
		$('item-x').value = drag.i.x;
		$('item-y').value = drag.i.y;
	});
	const endDrag = function () {
		if (drag) {
			drag.el.classList.remove('dragging');
			drag = null;
			select(selected, true);
		}
	};
	canvas.addEventListener('pointerup', endDrag);
	canvas.addEventListener('pointercancel', endDrag);
	canvas.addEventListener('keydown', function (e) {
		const step = e.shiftKey ? 5 : 1;
		const move = {ArrowLeft: [-step, 0], ArrowRight: [step, 0], ArrowUp: [0, -step], ArrowDown: [0, step]}[e.key];
		const el = e.target.closest('.lc-item');
		if (!el) {
			return;
		}
		if (e.key === 'Enter' || e.key === ' ') {
			e.preventDefault();
			select(el.dataset.field, true);
			return;
		}
		if (!move) {
			return;
		}
		e.preventDefault();
		const i = item(el.dataset.field);
		selected = i.field;
		const d = toLabel(move[0], move[1]);
		place(i, i.x + d[0], i.y + d[1]);
		select(i.field, true);
	});

	[['item-x', 'x'], ['item-y', 'y']].forEach(function (pair) {
		$(pair[0]).addEventListener('change', function () {
			const i = item(selected);
			const n = Number($(pair[0]).value);
			if ($(pair[0]).value === '' || !Number.isFinite(n)) {
				renderProps();
				return;
			}
			place(i, pair[1] === 'x' ? n : i.x, pair[1] === 'y' ? n : i.y);
			redraw();
		});
	});
	[['item-w', 'w', 10, 100], ['item-h', 'h', 5, 60]].forEach(function (spec) {
		$(spec[0]).addEventListener('change', function () {
			const i = item(selected);
			const n = Number($(spec[0]).value);
			if ($(spec[0]).value !== '' && Number.isFinite(n)) {
				i[spec[1]] = Math.round(clamp(n, spec[2], spec[3]));
				drawCanvas();
				place(i, i.x, i.y);
			}
			redraw();
		});
	});
	$('item-size').addEventListener('change', function () {
		item(selected).size = $('item-size').value;
		drawCanvas();
		const i = item(selected);
		place(i, i.x, i.y);
		redraw();
	});
	$('direction').addEventListener('change', function () {
		draft.direction = $('direction').value;
		redraw();
		draft.layout.forEach(function (i) {
			place(i, i.x, i.y);
		});
		redraw();
	});
	$('item-rotation').addEventListener('change', function () {
		const i = item(selected);
		i.rotation = Number($('item-rotation').value);
		redraw();
		place(i, i.x, i.y);
		redraw();
	});
	$('item-bold').addEventListener('change', function () {
		item(selected).bold = $('item-bold').checked;
		redraw();
	});
	$('item-bg').addEventListener('click', function (e) {
		const btn = e.target.closest('.bg-swatch');
		if (!btn) {
			return;
		}
		const i = item(selected);
		if (btn.dataset.bg) {
			i.bg = btn.dataset.bg;
		} else {
			delete i.bg;
		}
		redraw();
	});
	$('item-remove').addEventListener('click', function () {
		removeItem(selected);
	});

	const customModal = $('custom-modal');
	wireModal(customModal);
	$('add-image').addEventListener('click', function () {
		if (draft.images.length >= 4) {
			toast('A label can have at most 4 images.');
			return;
		}
		$('image-file').value = '';
		$('image-file').click();
	});
	$('image-file').addEventListener('change', function () {
		if (this.files[0]) {
			addImage(this.files[0]);
		}
	});
	$('image-rows').addEventListener('click', function (e) {
		if (e.target.dataset.imageRemove) {
			removeImage(e.target.dataset.imageRemove);
		}
	});
	$('add-custom').addEventListener('click', function () {
		openCustom(null);
	});
	$('custom-rows').addEventListener('click', function (e) {
		if (e.target.dataset.cfEdit) {
			openCustom(e.target.dataset.cfEdit);
		} else if (e.target.dataset.cfRemove) {
			removeCustom(e.target.dataset.cfRemove);
		}
	});
	$('cf-max').addEventListener('input', syncSample);
	$('cf-sample').addEventListener('input', syncSample);
	$('cf-default').addEventListener('input', syncSample);
	$('custom-form').addEventListener('submit', function (e) {
		e.preventDefault();
		const name = $('cf-name').value.trim();
		const taken = draft.customFields.some(function (c) {
			return c !== editingCustom && c.name.toLowerCase() === name.toLowerCase();
		}) || labelFields[draft.type].some(function (f) {
			return f.toLowerCase() === name.toLowerCase();
		});
		const msg = !name ? 'Enter a name.' : taken ? 'This label already has a field called ' + name + '.' : '';
		$('cf-name-error').textContent = msg;
		$('cf-name-error').hidden = !msg;
		if (msg) {
			$('cf-name').focus();
			return;
		}
		const data = {
			name: name,
			prompt: $('cf-prompt').value.trim(),
			maxLength: maxLength(),
			defaultValue: $('cf-default').value.trim().slice(0, maxLength()),
			showName: $('cf-show-name').checked,
			sample: $('cf-sample').value.trim().slice(0, maxLength())
		};
		closeModal(customModal);
		if (editingCustom) {
			Object.assign(editingCustom, data);
			customValues[editingCustom.id] = data.defaultValue || '';
			renderCustom();
			redraw();
			refreshValues();
			return;
		}
		const next = draft.customFields.reduce(function (m, c) {
			return Math.max(m, Number(c.id.slice(2)) || 0);
		}, 0) + 1;
		data.id = 'CF' + next;
		draft.customFields.push(data);
		renderCustom();
		addItem('custom:' + data.id);
		refreshValues();
	});

	document.querySelectorAll('input[name="product-scope"]').forEach(function (r) {
		r.addEventListener('change', function () {
			productScope = r.value;
			renderScopes();
			renderAll();
		});
	});
	document.querySelectorAll('input[name="plant-scope"]').forEach(function (r) {
		r.addEventListener('change', function () {
			plantScope = r.value;
			renderScopes();
			renderAll();
		});
	});
	$('product-search').addEventListener('input', renderProductList);
	$('plant-search').addEventListener('input', renderPlants);
	$('product-list').addEventListener('change', function (e) {
		const epn = e.target.value;
		draft.products = e.target.checked
			? draft.products.concat(epn)
			: draft.products.filter(function (x) { return x !== epn; });
		productCount();
		renderAll();
	});
	$('plant-list').addEventListener('change', function (e) {
		const code = e.target.value;
		draft.plants = plants.map(function (p) { return p.code; }).filter(function (c) {
			return c === code ? e.target.checked : draft.plants.indexOf(c) > -1;
		});
		plantCount();
		renderAll();
	});
	$('preview-product').addEventListener('change', function () {
		refreshValues();
	});
	$('preview-plant').addEventListener('change', function () {
		refreshValues();
	});

	$('label-form').addEventListener('submit', async function (e) {
		e.preventDefault();
		const data = snapshot();
		const problems = [];
		if (!data.name) {
			problems.push('Enter a name for the label.');
		}
		if (!data.layout.length) {
			problems.push('Add at least one item to the label.');
		}
		if (productScope === 'selected' && !data.products.length) {
			problems.push('Select at least one product, or choose All products.');
		}
		if (plantScope === 'selected' && !data.plants.length) {
			problems.push('Select at least one UP, or choose All UPs.');
		}
		if (problems.length) {
			$('form-error').innerHTML = problems.map(esc).join('<br>');
			$('form-error').hidden = false;
			if (!data.name) {
				$('name').focus();
			}
			return;
		}
		try {
			const saved = existing ? await api('PUT', '/labels/' + encodeURIComponent(existing.id), Object.assign({id: existing.id}, data))
				: await createLabel(data);
			$('form-error').hidden = true;
			await loadLabels();
			toast('Label ' + saved.id + ' "' + saved.name + '" saved.');
			openEditor(labels.find(function (l) { return l.id === saved.id; }) || saved, false);
		} catch (error) {
			$('form-error').textContent = 'Save failed: ' + error.message;
			$('form-error').hidden = false;
		}
	});

	async function createLabel(data) {
		for (let attempt = 0; ; attempt++) {
			data.id = nextLabelId(data.type);
			try {
				return await api('PUT', '/labels/' + encodeURIComponent(data.id), data, {'If-None-Match': '*'});
			} catch (error) {
				if (error.status !== 409 || attempt > 2) {
					throw error;
				}
				await loadLabels();
			}
		}
	}

	function leaveEditor(e) {
		if (e) {
			e.preventDefault();
		}
		if (confirmDiscard()) {
			showList();
		}
	}

	$('cancel').addEventListener('click', leaveEditor);
	$('crumb-labels').addEventListener('click', leaveEditor);

	const deleteModal = $('delete-modal');
	wireModal(deleteModal);
	$('delete').addEventListener('click', function () {
		$('delete-body').innerHTML = '<p style="margin:0"><strong>' + esc(existing.name) + '</strong> (' + esc(existing.id) + ') will be removed. ' +
			'Workstations will use another matching ' + existing.type + ' label after their next sync.</p>';
		openModal(deleteModal);
	});
	$('confirm-delete').addEventListener('click', async function () {
		const id = existing.id;
		try {
			await api('DELETE', '/labels/' + encodeURIComponent(id));
			closeModal(deleteModal);
			await loadLabels();
			showList();
			toast('Label ' + id + ' deleted.');
		} catch (error) {
			closeModal(deleteModal);
			$('form-error').textContent = 'Delete failed: ' + error.message;
			$('form-error').hidden = false;
		}
	});

	['weight', 'lot', 'serial'].forEach(function (id) {
		$(id).addEventListener('input', refreshValues);
	});
	$('custom-inputs').addEventListener('input', function (e) {
		if (e.target.dataset.custom) {
			customValues[e.target.dataset.custom] = e.target.value;
			refreshValues();
		}
	});

	window.addEventListener('popstate', function () {
		if (draft && !confirmDiscard()) {
			history.pushState(null, '', currentHash || location.pathname);
			return;
		}
		route();
	});

	window.addEventListener('beforeunload', function (e) {
		if (dirty()) {
			e.preventDefault();
			e.returnValue = '';
		}
	});

	Promise.all([api('GET', '/products'), api('GET', '/plants'), api('GET', '/labels'), api('GET', '/label-sizes')])
		.then(function (results) {
			products = results[0];
			plants = results[1];
			labels = results[2];
			labelSizes = results[3];
			route();
		})
		.catch(function (error) {
			$('rows').innerHTML = '<tr><td colspan="6" class="empty-row">Could not load labels: ' + esc(error.message) + '</td></tr>';
		});
})();
