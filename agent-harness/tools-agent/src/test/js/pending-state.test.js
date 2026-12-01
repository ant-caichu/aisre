const test = require("node:test");
const assert = require("node:assert");
const { afterEvent, afterStream } = require("../../main/resources/static/pending-state.js");

test("second confirm_required survives the end of the resumed stream", () => {
  assert.equal(afterEvent("confirm_required", false), true);
  assert.equal(afterStream(true), true);
});

test("confirm_result clears pending", () => {
  assert.equal(afterEvent("confirm_result", true), false);
});

test("start does not clear a visible approval card", () => {
  assert.equal(afterEvent("start", true), undefined);
});

test("done clears pending only when no card is visible", () => {
  assert.equal(afterEvent("done", false), false);
  assert.equal(afterEvent("done", true), true);
});

test("error keeps pending if the approval card is still open", () => {
  assert.equal(afterEvent("error", true), true);
  assert.equal(afterEvent("error", false), false);
});
