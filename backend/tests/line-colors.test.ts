import assert from "node:assert/strict";
import test from "node:test";
import { lineColors } from "../src/line-colors.js";

test("a line's colours are read with and without the sign in front, and always written the same way", () => {
  assert.deepEqual(lineColors("#F25210", "#000000"), { lineColor: "#f25210", lineTextColor: "#000000" });
  assert.deepEqual(lineColors("F25210", "FFFFFF"), { lineColor: "#f25210", lineTextColor: "#ffffff" });
  assert.deepEqual(lineColors(" #80c241 ", undefined), { lineColor: "#80c241" });
});

test("anything that is no colour is left out, and words need a ground", () => {
  for (const value of [undefined, null, 1, "", "#fff", "red", "#12345g", "#1234567", ["#123456"]]) {
    assert.deepEqual(lineColors(value, "#000000"), {});
    assert.deepEqual(lineColors("#123456", value), { lineColor: "#123456" });
  }
});
