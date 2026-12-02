/**
 * 询价单（本地 localStorage，无服务端）。
 * 角标 = SKU 种类数；数量不限制库存。
 */
(function (global) {
  var KEY = "chai_inquiry_cart";
  var CART_URL = "/h5/chai/sale-cart.html";
  var listeners = [];

  function emptyState() {
    return { items: [] };
  }

  function read() {
    try {
      var raw = global.localStorage.getItem(KEY);
      if (!raw) {
        return emptyState();
      }
      var data = JSON.parse(raw);
      if (!data || !Array.isArray(data.items)) {
        return emptyState();
      }
      return data;
    } catch (e) {
      return emptyState();
    }
  }

  function write(data) {
    global.localStorage.setItem(KEY, JSON.stringify(data));
    notify();
  }

  function notify() {
    var n = kindCount();
    listeners.forEach(function (fn) {
      try {
        fn(n);
      } catch (e) {
        /* ignore */
      }
    });
  }

  /** 单盒询价加收运费（元）；超过 1 盒包邮。 */
  var FREIGHT_FEE = 10;

  /** 仅对外别称；空 alias 不回退简称。 */
  function resolveWhAliasNames(item) {
    var names = item.whAliasNames || item.wh_alias_names;
    if (names && names.length) {
      return names.filter(function (n) {
        return !!n;
      });
    }
    var stocks = item.warehouseStocks || item.warehouse_stocks;
    if (!stocks || !stocks.length) {
      return [];
    }
    var out = [];
    stocks.forEach(function (w) {
      var qty = w.qty != null ? Number(w.qty) : 0;
      if (!(qty > 0)) {
        return;
      }
      var alias = w.alias || "";
      if (alias && out.indexOf(alias) < 0) {
        out.push(alias);
      }
    });
    return out;
  }

  function snapshotOf(item) {
    var cover = item.coverImage || item.cover_image || null;
    var urls = item.imageUrls || item.image_urls;
    if (!cover && urls && urls.length) {
      cover = urls[0];
    }
    var code = item.skuCode || item.sku_code || "";
    return {
      id: item.id,
      skuCode: code,
      name: item.name || "",
      brandName: item.brandName || item.brand_name || "",
      title: item.title || "",
      salePrice: item.salePrice != null ? item.salePrice : item.sale_price != null ? item.sale_price : null,
      salePriceShow: item.salePriceShow || item.sale_price_show || "",
      officialPriceShow: item.officialPriceShow || item.official_price_show || "",
      discountShow: item.discountShow || item.discount_show || "",
      gradeName: item.gradeName || item.grade_name || "",
      specShow: item.specShow || item.spec_show || "",
      prodBatchShow: item.prodBatchShow || item.prod_batch_show || "",
      expirationName: item.expirationName || item.expiration_name || "",
      coverImage: cover,
      spuId: item.spuId != null ? item.spuId : item.spu_id != null ? item.spu_id : null,
      whAliasNames: resolveWhAliasNames(item),
      totalQty: item.totalQty != null ? item.totalQty : item.total_qty != null ? item.total_qty : null,
      qtyNoBag: item.qtyNoBag != null ? item.qtyNoBag : item.qty_no_bag != null ? item.qty_no_bag : null,
      qtyDamaged: item.qtyDamaged != null ? item.qtyDamaged : item.qty_damaged != null ? item.qty_damaged : null,
      qtyDamagedNoBag:
        item.qtyDamagedNoBag != null
          ? item.qtyDamagedNoBag
          : item.qty_damaged_no_bag != null
            ? item.qty_damaged_no_bag
            : null,
    };
  }

  function kindCount() {
    return read().items.length;
  }

  function getItems() {
    return read().items.slice();
  }

  function findIndex(items, id) {
    for (var i = 0; i < items.length; i++) {
      if (String(items[i].id) === String(id)) {
        return i;
      }
    }
    return -1;
  }

  function add(item, delta) {
    if (!item || item.id == null) {
      return false;
    }
    var d = delta == null ? 1 : Number(delta);
    if (!d || isNaN(d)) {
      d = 1;
    }
    var data = read();
    var idx = findIndex(data.items, item.id);
    if (idx >= 0) {
      data.items[idx].qty = Math.max(1, (data.items[idx].qty || 1) + d);
      var snap = snapshotOf(item);
      Object.keys(snap).forEach(function (k) {
        if (k === "id") {
          return;
        }
        if (snap[k] != null && snap[k] !== "") {
          data.items[idx][k] = snap[k];
        }
      });
      data.items[idx].updatedAt = Date.now();
    } else {
      var row = snapshotOf(item);
      row.qty = Math.max(1, d);
      row.updatedAt = Date.now();
      data.items.push(row);
    }
    write(data);
    return true;
  }

  function setQty(id, qty) {
    var q = Number(qty);
    if (!q || isNaN(q) || q < 1) {
      remove(id);
      return;
    }
    var data = read();
    var idx = findIndex(data.items, id);
    if (idx < 0) {
      return;
    }
    data.items[idx].qty = Math.floor(q);
    data.items[idx].updatedAt = Date.now();
    write(data);
  }

  function remove(id) {
    var data = read();
    data.items = data.items.filter(function (it) {
      return String(it.id) !== String(id);
    });
    write(data);
  }

  function has(id) {
    if (id == null) {
      return false;
    }
    return findIndex(read().items, id) >= 0;
  }

  /**
   * 用同款新 SKU 替换 oldId 行：保留数量。若新 id 已在单中则失败。
   */
  function replace(oldId, newItem) {
    if (oldId == null || !newItem || newItem.id == null) {
      return false;
    }
    var data = read();
    var oldIdx = findIndex(data.items, oldId);
    if (oldIdx < 0) {
      return false;
    }
    var newId = newItem.id;
    if (String(newId) === String(oldId)) {
      return false;
    }
    if (findIndex(data.items, newId) >= 0) {
      return false;
    }
    var keepQty = Math.max(1, Math.floor(Number(data.items[oldIdx].qty) || 1));
    var snap = snapshotOf(newItem);
    var row = snap;
    row.qty = keepQty;
    row.updatedAt = Date.now();
    data.items[oldIdx] = row;
    write(data);
    return true;
  }

  function clear() {
    write(emptyState());
  }

  function toNum(v) {
    if (v == null || v === "") {
      return null;
    }
    var n = Number(v);
    return isNaN(n) ? null : n;
  }

  function plainAmount(n) {
    if (n == null || n === "" || isNaN(Number(n))) {
      return "0";
    }
    var s = String(Number(n));
    if (s.indexOf(".") >= 0) {
      s = s.replace(/\.?0+$/, "");
    }
    return s;
  }

  function lineAmount(it) {
    var price = toNum(it.salePrice);
    if (price == null) {
      return 0;
    }
    var qty = Number(it.qty) || 1;
    return price * qty;
  }

  function totalPcs() {
    var pcs = 0;
    getItems().forEach(function (it) {
      pcs += Number(it.qty) || 1;
    });
    return pcs;
  }

  /** 货款 Σ(salePrice × qty)；无数字售价按 0。 */
  function goodsAmount() {
    var sum = 0;
    getItems().forEach(function (it) {
      sum += lineAmount(it);
    });
    return Math.round(sum * 100) / 100;
  }

  /** 总件数=1 收运费，否则 0（包邮）。 */
  function freightFee() {
    return totalPcs() === 1 ? FREIGHT_FEE : 0;
  }

  function isFreeShipping() {
    return totalPcs() > 1;
  }

  /** 应付 = 货款 + 运费（包邮时运费为 0）。 */
  function totalAmount() {
    return Math.round((goodsAmount() + freightFee()) * 100) / 100;
  }

  function freightLabel() {
    if (isFreeShipping()) {
      return "包邮";
    }
    if (freightFee() > 0) {
      return "运费¥" + plainAmount(freightFee());
    }
    return "";
  }

  /**
   * 用最新商品信息补全快照（不改数量）；用于旧询价单补 skuCode 等。
   */
  function mergeSnapshot(id, item) {
    if (id == null || !item) {
      return;
    }
    var data = read();
    var idx = findIndex(data.items, id);
    if (idx < 0) {
      return;
    }
    var snap = snapshotOf(item);
    Object.keys(snap).forEach(function (k) {
      if (k === "id") {
        return;
      }
      if (snap[k] != null && snap[k] !== "") {
        data.items[idx][k] = snap[k];
      }
    });
    data.items[idx].updatedAt = Date.now();
    write(data);
  }

  /**
   * 对缺少 skuCode 的条目拉取详情并回填。callback(err) 可选。
   */
  function enrichMissingSkuCodes(callback) {
    var data = read();
    var need = data.items.filter(function (it) {
      return it.id != null && !(it.skuCode || it.sku_code);
    });
    if (!need.length) {
      if (callback) {
        callback(null);
      }
      return;
    }
    var left = need.length;
    var failed = false;
    var latest = read();
    need.forEach(function (it) {
      fetch("/chai/sku/sale/detail?id=" + encodeURIComponent(it.id))
        .then(function (res) {
          return res.json();
        })
        .then(function (body) {
          if (!(body && body.code === 0 && body.data)) {
            failed = true;
            return;
          }
          var idx = findIndex(latest.items, it.id);
          if (idx < 0) {
            return;
          }
          var snap = snapshotOf(body.data);
          Object.keys(snap).forEach(function (k) {
            if (k === "id") {
              return;
            }
            if (snap[k] != null && snap[k] !== "") {
              latest.items[idx][k] = snap[k];
            }
          });
          latest.items[idx].updatedAt = Date.now();
        })
        .catch(function () {
          failed = true;
        })
        .then(function () {
          left -= 1;
          if (left > 0) {
            return;
          }
          write(latest);
          if (callback) {
            callback(failed ? new Error("enrich failed") : null);
          }
        });
    });
  }

  function onChange(fn) {
    if (typeof fn === "function") {
      listeners.push(fn);
    }
  }

  function formatPriceShow(show) {
    if (!show) {
      return "";
    }
    return String(show)
      .trim()
      .replace(/\(/g, "（")
      .replace(/\)/g, "）");
  }

  function buildInquiryText() {
    var items = getItems();
    if (!items.length) {
      return "";
    }
    var blocks = ["【询价单】"];
    var totalPcs = 0;
    items.forEach(function (it) {
      var qty = it.qty || 1;
      totalPcs += qty;
      var name =
        it.title ||
        [it.brandName, it.name].filter(Boolean).join(" · ") ||
        "商品";
      var lines = [name];
      var grade = it.gradeName || it.grade_name;
      var spec = it.specShow || it.spec_show;
      var batch = it.prodBatchShow || it.prod_batch_show;
      var exp = it.expirationName || it.expiration_name;
      var official = formatPriceShow(
        it.officialPriceShow || it.official_price_show
      );
      var sale = formatPriceShow(it.salePriceShow || it.sale_price_show);
      if (!sale && it.salePrice != null) {
        sale = it.salePrice + "元";
      }
      if (grade) {
        lines.push("等级：" + grade);
      }
      if (spec) {
        lines.push("规格：" + spec);
      }
      if (batch) {
        lines.push("批次：" + batch);
      }
      if (exp) {
        lines.push("保质期：" + exp);
      }
      if (official && official !== "-") {
        lines.push("官方：" + official);
      }
      if (sale && sale !== "-") {
        lines.push("售价：" + sale);
      }
      lines.push("购买数量：" + qty);
      var whNames = it.whAliasNames || it.wh_alias_names || [];
      if (whNames.length) {
        lines.push("有货仓：" + whNames.join("、"));
      }
      blocks.push(lines.join("\n"));
    });
    var goods = goodsAmount();
    var freight = freightFee();
    var pay = totalAmount();
    var freightLine = isFreeShipping()
      ? "运费：包邮"
      : "运费：¥" + plainAmount(freight);
    blocks.push(
      "------------------------------\n" +
        "共 " +
        items.length +
        " 种，合计 " +
        totalPcs +
        " 件\n" +
        "货款：¥" +
        plainAmount(goods) +
        "\n" +
        freightLine +
        "\n" +
        "应付合计：¥" +
        plainAmount(pay)
    );
    return blocks.join("\n\n");
  }

  function copyText(text) {
    if (!text) {
      return Promise.reject(new Error("empty"));
    }
    if (global.navigator && global.navigator.clipboard && global.navigator.clipboard.writeText) {
      return global.navigator.clipboard.writeText(text).catch(function () {
        return fallbackCopy(text);
      });
    }
    return fallbackCopy(text);
  }

  function fallbackCopy(text) {
    return new Promise(function (resolve, reject) {
      var ta = document.createElement("textarea");
      ta.value = text;
      ta.setAttribute("readonly", "");
      ta.style.position = "fixed";
      ta.style.left = "-9999px";
      document.body.appendChild(ta);
      ta.select();
      try {
        var ok = document.execCommand("copy");
        document.body.removeChild(ta);
        if (ok) {
          resolve();
        } else {
          reject(new Error("copy failed"));
        }
      } catch (e) {
        document.body.removeChild(ta);
        reject(e);
      }
    });
  }

  function toast(msg) {
    var el = document.querySelector(".inquiry-toast");
    if (!el) {
      el = document.createElement("div");
      el.className = "inquiry-toast";
      document.body.appendChild(el);
    }
    el.textContent = msg;
    el.classList.add("show");
    clearTimeout(el._timer);
    el._timer = setTimeout(function () {
      el.classList.remove("show");
    }, 1800);
  }

  function paintBadge(root) {
    if (!root) {
      return;
    }
    var badge = root.querySelector(".inquiry-fab-badge");
    if (!badge) {
      return;
    }
    var n = kindCount();
    if (n > 0) {
      badge.hidden = false;
      badge.textContent = n > 99 ? "99+" : String(n);
    } else {
      badge.hidden = true;
      badge.textContent = "";
    }
  }

  /**
   * 在页面挂载右下角询价单入口。options.hiddenWhenEmpty 默认 false。
   */
  function mountFab(options) {
    options = options || {};
    if (document.getElementById("inquiryFab")) {
      paintBadge(document.getElementById("inquiryFab"));
      return document.getElementById("inquiryFab");
    }
    var a = document.createElement("a");
    a.id = "inquiryFab";
    a.className = "inquiry-fab";
    a.href = CART_URL;
    a.setAttribute("aria-label", "询价单");
    a.innerHTML =
      '<img class="inquiry-fab-icon" src="/h5/assets/image/cart.png" alt=""/>' +
      '<span class="inquiry-fab-badge" hidden></span>';
    document.body.appendChild(a);
    paintBadge(a);
    onChange(function () {
      paintBadge(a);
      if (options.hiddenWhenEmpty) {
        a.hidden = kindCount() === 0;
      }
    });
    if (options.hiddenWhenEmpty) {
      a.hidden = kindCount() === 0;
    }
    return a;
  }

  global.ChaiInquiryCart = {
    KEY: KEY,
    CART_URL: CART_URL,
    getItems: getItems,
    kindCount: kindCount,
    has: has,
    add: add,
    replace: replace,
    setQty: setQty,
    remove: remove,
    clear: clear,
    FREIGHT_FEE: FREIGHT_FEE,
    totalPcs: totalPcs,
    goodsAmount: goodsAmount,
    freightFee: freightFee,
    isFreeShipping: isFreeShipping,
    freightLabel: freightLabel,
    totalAmount: totalAmount,
    plainAmount: plainAmount,
    onChange: onChange,
    buildInquiryText: buildInquiryText,
    copyText: copyText,
    toast: toast,
    mountFab: mountFab,
    paintBadge: paintBadge,
    mergeSnapshot: mergeSnapshot,
    enrichMissingSkuCodes: enrichMissingSkuCodes,
  };
})(window);
