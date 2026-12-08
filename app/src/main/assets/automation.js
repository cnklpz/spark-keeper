/*
 * 注入到抖音网页版私信页里执行的脚本。只读页面结构、给出坐标、往输入框里放文字；
 * 点击和回车由 App 用真实的触摸 / 按键事件完成。
 * 抖音改版后发不出去，基本只需要改这个文件开头的选择器。
 * 语法保持保守（不用 ??=、Array.at 等），老一些的系统 WebView 也能跑。
 */
(function () {
  if (window.__sk) return;

  var SEL = {
    row: '[data-e2e="conversation-item"]',
    rowTitle: '.conversationConversationItemtitle, [class*="conversationConversationItemtitle"]',
    rowStreak: '.commonStreaknormalText, [class*="commonStreak"]',
    currentRow: '.conversationConversationItemcurConversation, [class*="ConversationItemcurConversation"]',
    chatHeader: '[class*="RightPanelHeader"], [class*="chatHeader"], [class*="ChatHeader"]',
    search: 'input[placeholder*="搜索"], [role="textbox"][placeholder*="搜索"]',
    searchItem: '[class*="SearchPanelitembox"], [class*="SearchPanelitem-box"], [class*="SearchPanelitem_box"]',
    searchItemName: '[class*="SearchPanelitemtitle"], [class*="SearchPanelitemname"]',
    searchItemChat: '[class*="SearchPanelitemchat_btn"]',
    listWrapper: '.conversationConversationListwrapper, [class*="conversationConversationListwrapper"]',
    editor: [
      '[data-e2e="msg-input"] [contenteditable="true"]',
      '[class*="messageEditor"][contenteditable="true"]',
      '[class*="messageEditor"] [contenteditable="true"]',
      '.DraftEditor-root [contenteditable="true"]',
      'div[contenteditable="true"]'
    ],
    sendButton: '[class*="messageMsgInputpublishBtn"], [data-e2e="msg-send"], [class*="e2e-send-msg"], [class*="sendBtn"], [class*="SendBtn"], button[aria-label*="发送"], [role="button"][aria-label*="发送"]',
    bubbleContent: '[data-e2e="msg-item-content"]',
    fromMe: '[class*="MessageBoxContentisFromMe"], [class*="messageMessageBoxisFromMe"]',
    sendFailed: '[aria-label*="重试"], [title*="重试"], [class*="sendFailed"], [class*="SendFailed"], [class*="SendStatusretry"]'
  };
  var LOGIN_WORDS = ['扫码登录', '验证码登录', '登录后查看', '登录后即可'];
  var SECURITY_WORDS = ['操作频繁', '操作太频繁', '发送过于频繁', '请稍后再试', '安全验证', '滑动验证', '人机验证', '访问受限', '验证身份'];
  var CHALLENGE_SELECTORS = ['#captcha_container', 'iframe[src*="verifycenter"]', '[class*="captcha_verify"]', '#uc-second-verify'];
  var LOGIN_PANEL = '#douyin_login_comp_flat_panel, #animate_qrcode_container, [data-e2e="login-qrcode"]';
  var READY = SEL.row + ', ' + SEL.rowTitle + ', ' + SEL.search;
  // 聊天内容里出现"安全验证"之类的字不算数，只看会话列表和消息区之外的文字
  var CHAT_CONTENT = '[class*="conversationConversation"], [class*="messageMessage"], [class*="MessageBox"], [contenteditable], [data-e2e="msg-item-content"]';

  function all(selector, root) {
    return Array.prototype.slice.call((root || document).querySelectorAll(selector));
  }
  function visible(el) {
    var r = el.getBoundingClientRect();
    var s = getComputedStyle(el);
    return r.width > 4 && r.height > 4 && s.visibility !== 'hidden' && s.display !== 'none';
  }
  function firstVisible(selector) {
    var list = all(selector);
    for (var i = 0; i < list.length; i++) if (visible(list[i])) return list[i];
    return null;
  }
  function textOf(el) {
    return ((el && el.textContent) || '').replace(/\s+/g, ' ').trim();
  }
  // 会话行标题区里除了昵称，还会挤着火花角标（"276"、"6 天后消失"、"重燃中 2/3"）和最后一条消息的时间。
  // 先按结构去掉这些子元素，再用文字规则把结尾残留的时间 / 角标削掉。
  var NAME_NOISE = '[class*="Streak"], [class*="streak"], [class*="time"], [class*="Time"], [class*="date"], [class*="Date"], [class*="tip"], [class*="Tip"], [class*="tag"], [class*="Tag"], [class*="badge"], [class*="Badge"], img, svg';
  var TIME_TAIL = /\s*(刚刚|\d+\s*(秒|分钟|小时|天|周|个月)前|(昨天|前天)\s*\d{1,2}:\d{2}|(星期|周)[一二三四五六日天](\s*\d{1,2}:\d{2})?|\d{4}[\/.\-]\d{1,2}[\/.\-]\d{1,2}(\s*\d{1,2}:\d{2})?|\d{1,2}[\/.\-]\d{1,2}(\s*\d{1,2}:\d{2})?|\d{1,2}:\d{2})$/;
  var STREAK_TAIL = /\s*(\d+\s*天后(消失|熄灭)|即将(消失|熄灭)|重燃中(\s*\d+\s*\/\s*\d+)?|火花\s*\d*)$/;
  function cleanName(text, hasStreak) {
    var name = text;
    for (var i = 0; i < 4; i++) {
      var next = name.replace(TIME_TAIL, '').replace(STREAK_TAIL, '');
      // 结尾的纯数字只有在这一行确实带火花角标时才当成天数削掉，免得误伤 "Tom 2" 这类昵称
      if (hasStreak) next = next.replace(/\s+\d{1,4}$/, '');
      next = next.trim();
      if (next === name || !next) break;
      name = next;
    }
    return name;
  }
  function nameOf(row, titleEl) {
    if (!titleEl) return '';
    // 标题选择器可能命中外层容器，取最里层那个
    var inner = all(SEL.rowTitle, titleEl).filter(function (el) { return !el.querySelector(SEL.rowTitle); });
    var el = inner.length ? inner[0] : titleEl;
    var clone = el.cloneNode(true);
    all(NAME_NOISE, clone).forEach(function (n) { n.remove(); });
    var stripped = textOf(clone);
    var raw = stripped || textOf(el);
    // 角标元素已经从克隆里删掉了，剩下的结尾数字是昵称自己的（"Tom 2"）；
    // 只有删完什么都不剩、只能用原文时，才可能混进火花天数
    var hasStreak = !stripped && !!row.querySelector(SEL.rowStreak);
    return cleanName(raw, hasStreak) || raw;
  }

  function rectOf(el) {
    var r = el.getBoundingClientRect();
    return { x: r.left, y: r.top, w: r.width, h: r.height };
  }
  /** 元素中心点；被别的东西盖住或在可视区外时返回 null */
  function hitPoint(el) {
    var r = el.getBoundingClientRect();
    var x = r.left + r.width / 2;
    var y = r.top + r.height / 2;
    if (x < 0 || y < 0 || x > window.innerWidth || y > window.innerHeight) return null;
    var top = document.elementFromPoint(x, y);
    return top && (el === top || el.contains(top)) ? { x: x, y: y } : null;
  }
  function findWord(words) {
    if (!document.body) return null;
    var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    for (var node = walker.nextNode(); node; node = walker.nextNode()) {
      var text = node.nodeValue;
      if (!text || text.length > 200) continue;
      var word = null;
      for (var i = 0; i < words.length; i++) if (text.indexOf(words[i]) >= 0) { word = words[i]; break; }
      if (!word) continue;
      var el = node.parentElement;
      if (!el || el.closest(CHAT_CONTENT) || el.closest('script, style, noscript') || !visible(el)) continue;
      return word;
    }
    return null;
  }

  /** 页面现在是什么状态：要验证 / 要登录 / 私信界面已就绪 */
  function probe() {
    var challengeEl = false;
    for (var i = 0; i < CHALLENGE_SELECTORS.length; i++) if (firstVisible(CHALLENGE_SELECTORS[i])) { challengeEl = true; break; }
    var panel = firstVisible(LOGIN_PANEL);
    var active = document.activeElement;
    var editable = active && active !== document.body && (active.isContentEditable || /^(INPUT|TEXTAREA)$/.test(active.tagName));
    return {
      challenge: challengeEl ? '验证码' : findWord(SECURITY_WORDS),
      login: !!panel || findWord(LOGIN_WORDS) !== null,
      ready: !!firstVisible(READY),
      loginRect: panel ? rectOf(panel) : null,
      focusRect: editable ? rectOf(active) : null,
      width: window.innerWidth,
      height: window.innerHeight,
      title: document.title || ''
    };
  }

  function pickConversation(el) {
    var keys = Object.keys(el);
    for (var i = 0; i < keys.length; i++) {
      var key = keys[i];
      if (key.indexOf('__reactProps$') === 0) {
        var conv = el[key] && el[key].conversation;
        if (conv) return conv;
      } else if (key.indexOf('__reactFiber$') === 0) {
        var fiber = el[key];
        for (var depth = 0; fiber && depth < 30; depth++, fiber = fiber.return) {
          var c = fiber.memoizedProps && fiber.memoizedProps.conversation;
          if (c && (c.id || c.conversationId)) return c;
        }
      }
    }
    return null;
  }
  function extValue(conv, key) {
    if (!conv) return null;
    var bags = [conv.ext, conv._ext, conv.bizExt, conv.coreInfo && conv.coreInfo.ext, conv.settingInfo && conv.settingInfo.ext];
    for (var i = 0; i < bags.length; i++) {
      var bag = bags[i];
      if (!bag) continue;
      var value = typeof bag.get === 'function' ? bag.get(key) : bag[key];
      if (typeof value === 'string' && value) return value;
    }
    return null;
  }

  /**
   * 读出当前渲染出来的会话行。列表是虚拟滚动，要配合 scroll 多次调用。
   * target = { extId, name }：顺便找出目标行，完整可见就给出中心点坐标，否则把它滚到中间。
   */
  function scan(target, nowSec) {
    var rowEls = all(SEL.row);
    if (!rowEls.length) {
      rowEls = all(SEL.rowTitle).map(function (t) {
        return t.closest('[data-index]') || (t.parentElement && t.parentElement.parentElement) || t;
      });
    }
    var rows = [];
    var targetMatches = 0;
    var targetRow = null;
    rowEls.forEach(function (row) {
      var titleEl = row.querySelector(SEL.rowTitle);
      var name = nameOf(row, titleEl);
      if (!name) return;

      var conv = null;
      try {
        conv = pickConversation(row) || (titleEl ? pickConversation(titleEl) : null);
      } catch (e) {
        conv = null;
      }
      var rawId = conv ? (conv.id != null ? conv.id : conv.conversationId) : null;
      var convId = rawId != null ? String(rawId) : '';
      var extId = convId ? 'conv:' + convId : null;
      var isGroup = conv ? conv.type === 2 || (!!convId && convId.indexOf(':') < 0) : false;
      // 群聊没法像单聊那样现建会话，发消息要用会话自带的 shortId 和 ticket，同步时一起存下
      var shortId = null;
      var ticket = null;
      if (conv && isGroup) {
        try {
          var sid = conv.shortId != null ? conv.shortId : conv.conversationShortId;
          if (sid != null && String(sid)) shortId = String(sid);
          if (typeof conv.ticket === 'string' && conv.ticket) ticket = conv.ticket;
        } catch (e) {
          shortId = null;
          ticket = null;
        }
      }

      // 火花：优先读会话对象里的数据，读不到再看行里的天数角标
      var streakDays = null;
      var sparkState = 'none';
      var streakEl = row.querySelector(SEL.rowStreak);
      var badge = textOf(streakEl).match(/\d+/);
      if (badge) {
        streakDays = Number(badge[0]);
        sparkState = 'lit';
      } else if (streakEl) {
        sparkState = 'lit';
      }
      if (streakEl) {
        var classes = String(streakEl.className) + ' ' + String((streakEl.parentElement && streakEl.parentElement.className) || '');
        if (/gray|grey|disable|expire|fade|dim/i.test(classes)) sparkState = 'fading';
      }
      if (streakDays === null) {
        var label = [row].concat(all('[aria-label]', row)).map(function (el) { return el.getAttribute('aria-label') || ''; }).join(' ');
        var m = label.match(/火花\D{0,6}(\d{1,4})/);
        if (m) {
          streakDays = Number(m[1]);
          if (sparkState === 'none') sparkState = 'lit';
        }
      }
      try {
        var raw = extValue(conv, 'a:consecutive_chat'); // "天数:上次互动时间:熄灭时间"
        var days = raw ? Number(raw.split(':')[0]) : NaN;
        if (isFinite(days) && days > 0) streakDays = days;
        var data = extValue(conv, 'a:consecutive_chat_data');
        var parsed = data ? JSON.parse(data) : null;
        var infos = parsed && parsed.flame_infos;
        if (Array.isArray(infos) && infos.length) {
          var sec = function (v) { return Number(v) > 1e11 ? Number(v) / 1000 : Number(v); };
          var activeInfo = null;
          for (var k = 0; k < infos.length; k++) {
            if (sec(infos[k].start) <= nowSec && nowSec < sec(infos[k].end)) { activeInfo = infos[k]; break; }
          }
          // 1 燃烧中，2 今天还没互发（变灰），3 已熄灭待重燃
          if (activeInfo && activeInfo.state === 1) sparkState = 'lit';
          else if (activeInfo && activeInfo.state === 2) sparkState = 'fading';
          else if (activeInfo && activeInfo.state === 3) sparkState = 'none';
        }
      } catch (e) {
        // 会话对象结构变了就只用角标的结果
      }

      var indexedEl = row.closest('[data-index]');
      var indexed = indexedEl && indexedEl.getAttribute('data-index');
      var pos = indexed ? 'i' + indexed : '';
      if (!pos) {
        // 没有序号属性时，用行在滚动内容里的绝对位置
        var scroller = row.parentElement;
        while (scroller && scroller.scrollHeight <= scroller.clientHeight + 4) scroller = scroller.parentElement;
        var offset = scroller
          ? row.getBoundingClientRect().top - scroller.getBoundingClientRect().top + scroller.scrollTop
          : row.getBoundingClientRect().top;
        pos = 'y' + Math.round(offset / 8);
      }

      var current = !!(row.matches(SEL.currentRow) || row.querySelector(SEL.currentRow) || row.closest(SEL.currentRow));
      rows.push({ extId: extId, isGroup: isGroup, shortId: shortId, ticket: ticket, name: name, streakDays: streakDays, sparkState: sparkState, current: current, pos: pos });

      if (target) {
        var hit = target.extId ? extId === target.extId : name === target.name;
        if (hit) {
          if (!targetRow) targetRow = row;
          targetMatches++;
        }
      }
    });

    var targetPoint = null;
    if (targetRow && targetMatches === 1) {
      targetPoint = hitPoint(targetRow);
      if (!targetPoint) targetRow.scrollIntoView({ block: 'center', behavior: 'instant' });
    }
    var header = null;
    var headers = all(SEL.chatHeader);
    for (var h = 0; h < headers.length; h++) if (headers[h].offsetWidth > 0) { header = textOf(headers[h]); break; }
    return { rows: rows, targetMatches: targetMatches, targetPoint: targetPoint, header: header };
  }

  /** 把会话列表滚到顶，或往下滚一段。返回是否真的滚动了。 */
  function scroll(to) {
    var scrollable = function (el) { return !!el && el.scrollHeight > el.clientHeight + 4; };
    var container = null;
    var wrappers = all(SEL.listWrapper);
    for (var i = 0; i < wrappers.length; i++) if (scrollable(wrappers[i])) { container = wrappers[i]; break; }
    if (!container) {
      var first = document.querySelector(SEL.row) || document.querySelector(SEL.rowTitle);
      for (var el = first ? first.parentElement : null; el; el = el.parentElement) {
        var overflow = getComputedStyle(el).overflowY;
        if (scrollable(el) && (overflow === 'auto' || overflow === 'scroll' || overflow === 'overlay')) { container = el; break; }
      }
    }
    if (!container) return { found: false, moved: false };
    var before = container.scrollTop;
    var top = to === 'top' ? 0 : before + Math.max(120, container.clientHeight * 0.4);
    container.scrollTo({ top: top, behavior: 'instant' });
    return { found: true, moved: Math.abs(container.scrollTop - before) > 1 };
  }

  function findEditor() {
    for (var i = 0; i < SEL.editor.length; i++) {
      var el = firstVisible(SEL.editor[i]);
      if (el) return el;
    }
    return null;
  }

  /** 输入框的位置和当前内容 */
  function editor() {
    var el = findEditor();
    if (!el) return { found: false };
    return {
      found: true,
      point: hitPoint(el),
      text: el.innerText || '',
      hasMedia: !!el.querySelector('img, svg, [data-emoji]'),
      focused: document.activeElement === el || el.contains(document.activeElement),
      docFocused: document.hasFocus()
    };
  }

  function caretToEnd(el) {
    var range = document.createRange();
    range.selectNodeContents(el);
    range.collapse(false);
    var selection = window.getSelection();
    selection.removeAllRanges();
    selection.addRange(range);
  }

  /** 把焦点放进输入框（触摸点击没能聚焦时的兜底） */
  function focusEditor() {
    var el = findEditor();
    if (!el) return false;
    el.focus();
    caretToEnd(el);
    return document.activeElement === el || el.contains(document.activeElement);
  }

  /** 清空输入框 */
  function clearEditor() {
    var el = findEditor();
    if (!el) return false;
    el.focus();
    var range = document.createRange();
    range.selectNodeContents(el);
    var selection = window.getSelection();
    selection.removeAllRanges();
    selection.addRange(range);
    if ((el.innerText || '').replace(/\s+/g, '') !== '' || el.querySelector('img, svg, [data-emoji]')) document.execCommand('delete');
    return true;
  }

  /** 在光标处插入文字，换行用 \n。走的是浏览器的编辑命令，页面收到的是正常的输入事件。 */
  function insertText(text) {
    var el = findEditor();
    if (!el) return false;
    if (!(document.activeElement === el || el.contains(document.activeElement))) {
      el.focus();
      caretToEnd(el);
    }
    var lines = String(text).split('\n');
    var ok = true;
    for (var i = 0; i < lines.length; i++) {
      if (lines[i]) ok = document.execCommand('insertText', false, lines[i]) && ok;
      if (i < lines.length - 1) ok = document.execCommand('insertLineBreak') && ok;
    }
    return ok;
  }

  function sendButton() {
    var el = firstVisible(SEL.sendButton);
    return el ? hitPoint(el) : null;
  }

  /**
   * mark=true：给现有的"自己发出的消息"都打上标记；
   * mark=false：看最下面那条自己的消息是不是新出现的，以及它旁边有没有发送失败的标记。
   */
  function bubbles(mark) {
    var mine = all(SEL.bubbleContent).filter(function (el) { return el.closest(SEL.fromMe); });
    if (mark) {
      mine.forEach(function (el) { el.setAttribute('data-sk-seen', '1'); });
      return { fresh: null, freshFailed: false };
    }
    var lowest = null;
    mine.forEach(function (el) {
      if (!lowest || el.getBoundingClientRect().bottom >= lowest.getBoundingClientRect().bottom) lowest = el;
    });
    // 新消息一定排在最下面。最下面那条如果是之前就有的，说明没有新消息
    if (!lowest || lowest.hasAttribute('data-sk-seen')) return { fresh: null, freshFailed: false };
    // 往上找到"只包着这一条消息"的最大容器，失败标记只在这里面找
    var box = lowest;
    for (var depth = 0; depth < 6; depth++) {
      var parent = box.parentElement;
      if (!parent || parent.querySelectorAll(SEL.bubbleContent).length !== 1) break;
      if (parent.querySelector('[contenteditable="true"], ' + SEL.row)) break;
      box = parent;
    }
    var failed = !!box.querySelector(SEL.sendFailed) || /发送失败|重新发送/.test(box.textContent || '');
    return { fresh: lowest.textContent || '', freshFailed: failed };
  }

  /** 搜索框的位置和内容 */
  function searchBox() {
    var el = firstVisible(SEL.search);
    if (!el) return { found: false };
    return { found: true, point: hitPoint(el), value: el.value != null ? el.value : el.textContent || '' };
  }

  /** 往搜索框里填字（空字符串表示清空） */
  function setSearch(text) {
    var el = firstVisible(SEL.search);
    if (!el) return false;
    el.focus();
    if (typeof el.select === 'function') el.select();
    else {
      var range = document.createRange();
      range.selectNodeContents(el);
      var selection = window.getSelection();
      selection.removeAllRanges();
      selection.addRange(range);
    }
    if (text) return document.execCommand('insertText', false, text);
    var current = el.value != null ? el.value : el.textContent || '';
    return current ? document.execCommand('delete') : true;
  }

  /** 搜索结果里昵称完全等于 name 的条目 */
  function searchResults(name) {
    var out = [];
    all(SEL.searchItem).forEach(function (item) {
      if (textOf(item.querySelector(SEL.searchItemName)) !== name) return;
      var button = item.querySelector(SEL.searchItemChat);
      out.push({ point: hitPoint(button || item) });
    });
    return out;
  }

  /** 尽力读一下当前登录账号的昵称（读不到就算了） */
  function selfName() {
    try {
      var el = document.getElementById('RENDER_DATA');
      if (el && el.textContent) {
        var data = JSON.parse(decodeURIComponent(el.textContent));
        var found = null;
        var walk = function (node, depth) {
          if (found || !node || typeof node !== 'object' || depth > 6) return;
          if (node.info && typeof node.info.nickname === 'string' && node.info.nickname && (node.isLogin || node.info.uid)) { found = node.info.nickname; return; }
          for (var key in node) if (Object.prototype.hasOwnProperty.call(node, key)) walk(node[key], depth + 1);
        };
        walk(data, 0);
        if (found) return found;
      }
    } catch (e) {
      // 页面数据结构变了
    }
    return null;
  }

  // 登录框按手机排版：去掉手机上用不了的扫码栏、右上角的关闭按钮和黑色遮罩，
  // 登录框收窄到只剩手机号 / 验证码表单，App 再把画面放大到这个框的宽度。
  // 只靠抖音登录组件的 id（douyin_login_comp_*），类名是混淆过的，不用。
  var LOGIN_CSS = [
    '#douyin_login_landing_flat_container > :not(:has(input)) { display: none !important; }',
    '#douyin_login_landing_flat_container { justify-content: center !important; padding: 0 !important; margin: 0 !important; width: auto !important; }',
    '#douyin_login_landing_flat_container > :has(input) { width: 280px !important; margin: 0 auto !important; padding: 0 !important; border: 0 !important; }',
    '#douyin_login_comp_flat_panel { width: 320px !important; min-width: 0 !important; height: auto !important; min-height: 0 !important; padding-bottom: 20px !important; box-shadow: none !important; }',
    '#douyin_login_comp_flat_panel_picture { display: none !important; }',
    '#douyin_login_comp_flat_panel_header > :not(#douyin_login_comp_flat_panel_title) { display: none !important; }',
    'div:has(> #login-panel-new), div:has(> div > #login-panel-new) { background: #fff !important; }'
  ].join(String.fromCharCode(10));

  /** 套用登录框样式（重复调用没关系），返回登录框的位置；页面上没有登录框时返回 null */
  function styleLogin() {
    var panel = document.getElementById('douyin_login_comp_flat_panel');
    if (!panel || !document.head) return { rect: null };
    var st = document.getElementById('sk-login-style');
    if (!st) {
      st = document.createElement('style');
      st.id = 'sk-login-style';
      st.textContent = LOGIN_CSS;
      document.head.appendChild(st);
    }
    return { rect: visible(panel) ? rectOf(panel) : null };
  }

  // ── App 自己的登录界面：读登录表单的状态、清空 / 兜底填写输入框 ──
  // 打字和点按钮都由 App 用真实的输入法 / 触摸完成；滑块之类的验证不碰，交给用户在网页里自己做。
  var LOGIN_ERROR_WORDS = /错误|失败|频繁|稍后|不正确|有误|过期|异常|上限|不存在|无效|不支持|违规|封禁/;
  function loginInputs() {
    var panel = document.getElementById('douyin_login_comp_flat_panel');
    if (!panel) return null;
    return {
      panel: panel,
      phone: document.getElementById('normal-input') || panel.querySelector('input[placeholder*="手机号"]'),
      code: document.getElementById('button-input') || panel.querySelector('input[placeholder*="验证码"]'),
      submit: document.getElementById('douyin_login_comp_btn_id')
    };
  }
  function loginSendButton(code) {
    var box = code ? code.parentElement : null;
    for (var i = 0; i < 4 && box; i++) {
      var hit = all('span, div, button, a', box).filter(function (el) {
        return el.children.length === 0 && visible(el) && /获取验证码|重新(获取|发送)|\d+\s*(s|秒)/.test(textOf(el));
      });
      if (hit.length) return hit[0];
      box = box.parentElement;
    }
    return null;
  }
  function loginError(panel, skip) {
    var pool = all('*', panel).concat(all('[class*="toast"], [class*="Toast"], [role="alert"]'));
    for (var i = 0; i < pool.length; i++) {
      var el = pool[i];
      if (el.children.length > 0 || !visible(el)) continue;
      // "获取验证码"按钮可点时是红字，登录按钮是红底白字，都不是错误
      if (skip && skip.some(function (s) { return s && (s === el || s.contains(el) || el.contains(s)); })) continue;
      var t = textOf(el);
      if (!t || t.length > 60 || el.closest('a')) continue;
      var c = getComputedStyle(el).color.match(/\d+(\.\d+)?/g) || [];
      var red = c.length >= 3 && +c[0] > 190 && +c[1] < 110 && +c[2] < 120;
      if (LOGIN_ERROR_WORDS.test(t) || (red && t.length > 3)) return t;
    }
    return null;
  }
  function loginForm() {
    var f = loginInputs();
    if (!f || !visible(f.panel) || !f.phone || !f.code || !f.submit) return { ok: false };
    var send = loginSendButton(f.code);
    if (!send) return { ok: false };
    return {
      ok: true,
      phone: visible(f.phone) ? rectOf(f.phone) : null,
      code: visible(f.code) ? rectOf(f.code) : null,
      send: rectOf(send),
      sendText: textOf(send),
      submit: rectOf(f.submit),
      phoneValue: f.phone.value || '',
      codeValue: f.code.value || '',
      error: loginError(f.panel, [send, f.submit, f.phone, f.code])
    };
  }
  /** 清空（value 为空串）或直接写入输入框，并让它获得焦点。用 React 认得的原生 setter + input 事件 */
  function setLoginInput(which, value) {
    var f = loginInputs();
    var el = f ? (which === 'phone' ? f.phone : f.code) : null;
    if (!el) return null;
    el.focus();
    var desc = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
    desc.set.call(el, value);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
    return el.value;
  }

  // ── 「在网页里查看」：把私信页排成手机 App 的样子 ──
  // 页面仍按 1366 宽布局；私信容器固定铺满屏幕、按屏幕宽度 zoom 放大，单栏显示：
  // 先是会话列表，点一个会话后整屏显示聊天，左上角返回。抖音的私信是深色主题，整体反色成浅色，图片再反回来。
  var VIEW_INV = 'invert(1) hue-rotate(180deg)';
  var VIEW_ROOT = '#imSaasContainerId';
  function viewCss(z, w, h) {
    var R = VIEW_ROOT;
    return [
      'html,body{overflow:hidden!important}',
      R + '{position:fixed!important;left:0!important;top:0!important;right:auto!important;bottom:auto!important;margin:0!important;' +
        'width:' + w + 'px!important;height:' + h + 'px!important;zoom:' + z + ';z-index:2147483000!important;background:#000!important;filter:' + VIEW_INV + '}',
      R + ' img,' + R + ' video,' + R + ' canvas{filter:' + VIEW_INV + '}',
      R + ' *{scrollbar-width:none!important}',
      R + ' ::-webkit-scrollbar{display:none!important}',
      R + '>.semi-resizable-resizable{width:100%!important;max-width:none!important;min-width:0!important;flex:1 1 auto!important}',
      R + ':not(.sk-chat)>[class*="componentsRightPanelwrapper"]{display:none!important}',
      R + '.sk-chat>.semi-resizable-resizable{display:none!important}',
      R + '.sk-chat>[class*="componentsRightPanelwrapper"]{left:0!important;width:100%!important;max-width:none!important}',
      // 标题栏左边让出返回按钮的位置
      R + '.sk-chat [class*="RightPanelHeaderconvHeader"]{padding-left:40px!important}',
      // 自己发的：黑底白字；对方的：浅灰底（反色前的颜色）
      R + ' [class*="MessageItemTextisFromMe"] [class*="bubbleContent"]{background:#fff!important}',
      R + ' [class*="MessageItemTextisFromMe"] [class*="bubbleContent"] *{color:#000!important}',
      R + ' [class*="MessageItemText"]:not([class*="isFromMe"]) [class*="bubbleContent"],' + R + ' [class*="Sharecard"]{background:#141414!important}',
      '#sk-view-back{display:none;position:absolute;left:0;top:0;width:44px;height:60px;z-index:10;border:0;padding:0;margin:0;background:transparent;cursor:pointer;-webkit-tap-highlight-color:transparent}',
      R + '.sk-chat #sk-view-back{display:block}',
      '#sk-view-back:active{background:rgba(255,255,255,.08)}',
      '#sk-view-back svg{width:22px;height:22px;margin:15px 0 0 12px;display:block}'
    ].join(String.fromCharCode(10));
  }
  function viewOpenChat(e) {
    var t = e.target;
    if (!t || !t.closest) return;
    if (t.closest(SEL.row) || t.closest(SEL.searchItem) || t.closest(SEL.searchItemChat)) {
      var root = document.querySelector(VIEW_ROOT);
      if (root) root.classList.add('sk-chat');
      // 打开会话时抖音会自动聚焦输入框、弹出键盘；查看用不着，刚打开的这一会儿把焦点拿掉（之后用户自己点输入框照常）
      [60, 400, 1000].forEach(function (ms) {
        setTimeout(function () {
          var a = document.activeElement;
          if (a && a !== document.body && (a.isContentEditable || a.tagName === 'TEXTAREA') && a.blur) a.blur();
        }, ms);
      });
    }
  }
  function viewBack() {
    var root = document.querySelector(VIEW_ROOT);
    if (!root || !root.classList.contains('sk-chat')) return false;
    root.classList.remove('sk-chat');
    return true;
  }
  function styleView() {
    var root = document.querySelector(VIEW_ROOT);
    if (!root || !document.head || !screen.width) return { ok: false, chat: false };
    var z = innerWidth / screen.width;
    var w = Math.round(innerWidth / z);
    var h = Math.floor(innerHeight / z);
    var st = document.getElementById('sk-view-style');
    if (!st) {
      st = document.createElement('style');
      st.id = 'sk-view-style';
      document.head.appendChild(st);
    }
    var css = viewCss(z, w, h);
    if (st.textContent !== css) st.textContent = css;
    if (!window.__skViewHooked) {
      window.__skViewHooked = 1;
      document.addEventListener('click', viewOpenChat, true);
      // 键盘弹出 / 收起时高度变了，跟着改
      window.addEventListener('resize', function () { if (document.getElementById('sk-view-style')) styleView(); });
    }
    if (!document.getElementById('sk-view-back')) {
      var b = document.createElement('button');
      b.id = 'sk-view-back';
      b.type = 'button';
      b.setAttribute('aria-label', '返回会话列表');
      // 反色前画白色，显示出来是黑色
      b.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M15 18l-6-6 6-6"/></svg>';
      b.addEventListener('click', function (e) { e.preventDefault(); e.stopPropagation(); viewBack(); }, true);
      root.appendChild(b);
    }
    return { ok: true, chat: root.classList.contains('sk-chat') };
  }

  window.__sk = {
    version: 1,
    probe: probe,
    styleLogin: styleLogin,
    styleView: styleView,
    loginForm: loginForm,
    setLoginInput: setLoginInput,
    viewBack: viewBack,
    scan: scan,
    scroll: scroll,
    editor: editor,
    focusEditor: focusEditor,
    clearEditor: clearEditor,
    insertText: insertText,
    sendButton: sendButton,
    bubbles: bubbles,
    searchBox: searchBox,
    setSearch: setSearch,
    searchResults: searchResults,
    selfName: selfName
  };
})();
