// Highlights and places inside an EPUB chapter, as EPUB CFIs that epub.js (the web reader)
// reads and writes too. Nothing is added inside <body>, so the CFIs of the book stay valid:
// highlights are coloured boxes laid over the text, in an element after <body>.
(function () {
  if (window.lisekMarks) return;
  var COLORS = { yellow: '#facc15', green: '#4ade80', blue: '#60a5fa', pink: '#f472b6' };
  var root = document.documentElement;
  var marks = [];
  var layer = null;

  function texts(element) {
    return Array.prototype.filter.call(element.childNodes, function (n) { return n.nodeType === 3; });
  }

  // Elements are even steps, text nodes odd ones, counted like epub.js does.
  function steps(node) {
    var out = [];
    while (node && node !== root) {
      var parent = node.parentNode;
      if (!parent) return null;
      out.unshift(node.nodeType === 3
        ? 1 + 2 * texts(parent).indexOf(node)
        : 2 * (1 + Array.prototype.indexOf.call(parent.children, node)));
      node = parent;
    }
    return node ? out : null;
  }

  // A range may start or end at an element: move the edge to the text beside it.
  function edge(container, offset, end) {
    if (container.nodeType === 3) return { node: container, offset: offset };
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    var point = document.createRange();
    point.setStart(container, offset);
    var before = null;
    var node;
    while ((node = walker.nextNode())) {
      if (point.comparePoint(node, 0) >= 0) {
        if (!end) return { node: node, offset: 0 };
        break;
      }
      before = node;
    }
    return end && before ? { node: before, offset: before.length } : null;
  }

  function path(list) {
    return list.map(function (n) { return '/' + n; }).join('');
  }

  function pointCfi(base, node, offset) {
    var s = steps(node);
    return s && 'epubcfi(' + base + '!' + path(s) + ':' + offset + ')';
  }

  function rangeCfi(base, range) {
    var a = edge(range.startContainer, range.startOffset, false);
    var b = edge(range.endContainer, range.endOffset, true);
    if (!a || !b) return null;
    var from = steps(a.node);
    var to = steps(b.node);
    if (!from || !to) return null;
    var shared = 0;
    while (shared < from.length - 1 && shared < to.length - 1 && from[shared] === to[shared]) shared++;
    return 'epubcfi(' + base + '!' + path(from.slice(0, shared)) +
      ',' + path(from.slice(shared)) + ':' + a.offset +
      ',' + path(to.slice(shared)) + ':' + b.offset + ')';
  }

  function walk(text) {
    var parts = text.split(':');
    var node = root;
    var list = parts[0].split('/').filter(Boolean);
    for (var i = 0; i < list.length; i++) {
      var n = parseInt(list[i], 10);
      if (!(n > 0)) return null;
      node = n % 2 ? texts(node)[(n - 1) / 2] : node.children[n / 2 - 1];
      if (!node) return null;
    }
    var length = node.nodeType === 3 ? node.length : node.childNodes.length;
    return { node: node, offset: Math.min(parseInt(parts[1], 10) || 0, length) };
  }

  function resolve(cfi) {
    var inner = cfi.replace(/^epubcfi\(/, '').replace(/\)$/, '').replace(/\[[^\]]*\]/g, '');
    var bang = inner.indexOf('!');
    if (bang < 0) return null;
    var parts = inner.slice(bang + 1).split(',');
    var a = walk(parts[0] + (parts[1] || ''));
    var b = parts.length > 2 ? walk(parts[0] + parts[2]) : a;
    if (!a || !b) return null;
    var range = document.createRange();
    try {
      range.setStart(a.node, a.offset);
      range.setEnd(b.node, b.offset);
    } catch (e) {
      return null;
    }
    return range;
  }

  function draw() {
    if (layer) layer.remove();
    layer = document.createElement('div');
    layer.style.cssText = 'position:absolute;left:0;top:0;width:0;height:0;pointer-events:none';
    marks.forEach(function (mark) {
      var range = resolve(mark.locator);
      if (!range) return;
      Array.prototype.forEach.call(range.getClientRects(), function (r) {
        var box = document.createElement('div');
        box.style.cssText = 'position:absolute;opacity:.35;pointer-events:none;background:' +
          (COLORS[mark.color] || COLORS.yellow) +
          ';left:' + (r.left + window.pageXOffset) + 'px;top:' + (r.top + window.pageYOffset) +
          'px;width:' + r.width + 'px;height:' + r.height + 'px';
        layer.appendChild(box);
      });
    });
    root.appendChild(layer);
  }

  window.addEventListener('resize', draw);
  // Pictures that load late move the text.
  document.addEventListener('load', draw, true);

  window.lisekMarks = {
    set: function (list) { marks = list; draw(); },

    selection: function (base, max) {
      var s = window.getSelection();
      if (!s || s.rangeCount === 0 || s.isCollapsed) return null;
      var quote = s.toString().trim();
      var cfi = quote && rangeCfi(base, s.getRangeAt(0));
      return cfi ? { locator: cfi, quote: quote.slice(0, max) } : null;
    },

    // The first text on the screen.
    here: function (base) {
      var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
      var node;
      while ((node = walker.nextNode())) {
        if (!node.data.trim()) continue;
        var range = document.createRange();
        range.selectNodeContents(node);
        if (range.getBoundingClientRect().bottom <= 0) continue;
        // A long paragraph that began above: its first character still on the screen.
        var low = 0;
        var high = node.length - 1;
        while (low < high) {
          var middle = (low + high) >> 1;
          range.setStart(node, middle);
          range.setEnd(node, middle + 1);
          if (range.getBoundingClientRect().bottom > 0) high = middle; else low = middle + 1;
        }
        return {
          locator: pointCfi(base, node, low),
          quote: node.data.slice(low, low + 120).replace(/\s+/g, ' ').trim()
        };
      }
      return null;
    },

    go: function (cfi) {
      var range = resolve(cfi);
      if (!range) return false;
      var start = range.startContainer;
      if (range.collapsed && start.nodeType === 3 && range.startOffset < start.length) {
        range.setEnd(start, range.startOffset + 1);
      }
      var r = range.getBoundingClientRect();
      window.scrollTo(0, Math.max(0, r.top + window.pageYOffset - window.innerHeight * 0.15));
      return true;
    }
  };
})();
