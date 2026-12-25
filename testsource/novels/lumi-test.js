"use strict";
// A source for the made-up site in site.mjs, in the shape that LNReader's tools give one.
var __importDefault = (this && this.__importDefault) || function (mod) { return mod && mod.__esModule ? mod : { default: mod }; };
Object.defineProperty(exports, "__esModule", { value: true });
var cheerio_1 = require("cheerio");
var fetch_1 = require("@libs/fetch");
var storage_1 = require("@libs/storage");
var novelStatus_1 = require("@libs/novelStatus");
var dayjs_1 = __importDefault(require("dayjs"));

function TestNovels() {
  this.id = "lumi.test";
  this.name = "Lumi Test Novels";
  this.icon = "";
  this.site = "%SITE%";
  this.version = "%VERSION%";
  this.shout = storage_1.storage.get("shout");
  this.pluginSettings = {
    shout: { value: false, label: "Shout every chapter", type: "Switch" },
    greeting: { value: "", label: "A word before every chapter" },
    size: { value: "all", label: "Chapters to show", type: "Select", options: [{ label: "All", value: "all" }, { label: "Half", value: "half" }] },
  };
  this.filters = { sort: { label: "Sort by", type: "Picker", value: "name", options: [{ label: "Name", value: "name" }] } };
}

function get(url) {
  return fetch_1.fetchApi(url).then(function (r) {
    if (!r.ok) throw new Error("Could not reach site (" + r.status + ")");
    return r.text();
  });
}

TestNovels.prototype.cards = function (html) {
  var $ = (0, cheerio_1.load)(html);
  return $(".novel").map(function (i, el) {
    return { name: $(el).find("a").text(), path: $(el).find("a").attr("href"), cover: $(el).find("img").attr("src") };
  }).get();
};

TestNovels.prototype.popularNovels = function (page, options) {
  if (options.filters.sort.value !== "name") throw new Error("The filters are missing");
  return get(this.site + "/novels?page=" + page + (options.showLatestNovels ? "&latest=1" : "")).then(this.cards);
};

TestNovels.prototype.searchNovels = function (term, page) {
  if (page !== 1) return Promise.resolve([]);
  return get(this.site + "/search?q=" + encodeURIComponent(term)).then(this.cards);
};

TestNovels.prototype.rows = function ($, page) {
  return $("li").map(function (i, el) {
    return { name: $(el).find("a").text(), path: $(el).find("a").attr("href"), releaseTime: (0, dayjs_1.default)($(el).find("time").text()).toISOString(), page: String(page) };
  }).get();
};

TestNovels.prototype.parseNovel = function (path) {
  var self = this;
  return get(this.site + path).then(function (html) {
    var $ = (0, cheerio_1.load)(html);
    return {
      path: path, name: $("h1").text(), cover: $("img.cover").attr("src"), author: $(".author").text(), genres: $(".genres").text(), summary: $(".summary").text(),
      status: $(".status").text() || novelStatus_1.NovelStatus.Unknown, chapters: self.rows($, 1), totalPages: Number($("ul").attr("data-pages")),
    };
  });
};

TestNovels.prototype.parsePage = function (path, page) {
  var self = this;
  return get(this.site + path + "/chapters?page=" + page).then(function (html) {
    return { chapters: self.rows((0, cheerio_1.load)(html), page) };
  });
};

TestNovels.prototype.parseChapter = function (path) {
  var self = this;
  return get(this.site + path).then(function (html) {
    var $ = (0, cheerio_1.load)(html);
    $(".text script, .text .ad").remove();
    storage_1.storage.set("last", path);
    var text = $(".text").html();
    var greeting = storage_1.storage.get("greeting");
    if (greeting) text = "<p>" + greeting + "</p>" + text;
    return self.shout ? text.toUpperCase() : text;
  });
};

exports.default = new TestNovels();
