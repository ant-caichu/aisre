/*
 * Pending-approval state transitions for the console.
 *
 * Kept dependency-free and exported for Node's test runner so the second-HITL-round
 * bug (unconditionally clearing `pending` when the resumed stream ends) cannot regress.
 */
(function (root, factory) {
  if (typeof module === "object" && module.exports) {
    module.exports = factory();
  } else {
    root.PendingState = factory();
  }
})(typeof globalThis !== "undefined" ? globalThis : this, function () {
  /**
   * @param {string} event SSE event name
   * @param {boolean} cardVisible whether the approval card is currently visible
   * @returns {boolean|undefined} new pending value, or undefined for "no change"
   */
  function afterEvent(event, cardVisible) {
    if (event === "confirm_required") return true;
    if (event === "confirm_result") return false;
    if (event === "done" || event === "error") return Boolean(cardVisible);
    return undefined;
  }

  /** After an SSE stream ends, pending is exactly "is the approval card still open". */
  function afterStream(cardVisible) {
    return Boolean(cardVisible);
  }

  return { afterEvent, afterStream };
});
