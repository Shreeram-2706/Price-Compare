import test from "node:test";
import assert from "node:assert/strict";
import {
  canShowVerifiedSavings,
  extractPackageAndUnitPrice,
  extractSellerAndMarketplace,
  sortOfferList,
} from "./procurementUiUtils.js";

test("sortOfferList sorts by price, match score, and availability", () => {
  const offers = [
    { offerId: 1, price: 300, availability: "UNKNOWN", _matchExplanation: { matchScore: 50 } },
    { offerId: 2, price: 200, availability: "OUT_OF_STOCK", _matchExplanation: { matchScore: 100 } },
    { offerId: 3, price: 250, availability: "IN_STOCK", _matchExplanation: { matchScore: 75 } },
  ];

  assert.deepEqual(sortOfferList(offers, "PRICE_LOW_TO_HIGH").map((o) => o.offerId), [2, 3, 1]);
  assert.deepEqual(sortOfferList(offers, "PRICE_HIGH_TO_LOW").map((o) => o.offerId), [1, 3, 2]);
  assert.deepEqual(sortOfferList(offers, "MATCH_SCORE").map((o) => o.offerId), [2, 3, 1]);
  assert.deepEqual(sortOfferList(offers, "AVAILABILITY").map((o) => o.offerId), [3, 1, 2]);
});

test("extractSellerAndMarketplace keeps marketplace separate and preserves UNKNOWN", () => {
  const fk = extractSellerAndMarketplace(
    { retailer: "Flipkart", sourceProvider: "Flipkart", specifications: {} },
    null
  );
  assert.equal(fk.marketplace, "Flipkart");
  assert.equal(fk.seller, "UNKNOWN");

  const im = extractSellerAndMarketplace(
    { retailer: "IndiaMART - Apex Paper Mart", sourceProvider: "IndiaMART" },
    null
  );
  assert.equal(im.marketplace, "IndiaMART");
  assert.equal(im.seller, "Apex Paper Mart");
});

test("extractPackageAndUnitPrice computes unit price only when sheets/units present", () => {
  const withSheets = extractPackageAndUnitPrice({
    productName: "JK Copier A4 Paper 80 GSM (500 Sheets)",
    price: 250,
  });
  assert.equal(withSheets.packageLabel, "500 sheets");
  assert.equal(withSheets.unitPrice, 0.5);
  assert.equal(withSheets.unitLabel, "sheet");

  const noQty = extractPackageAndUnitPrice({
    productName: "TNPL A4 Paper 80 GSM",
    price: 415,
  });
  assert.equal(noQty.packageLabel, null);
  assert.equal(noQty.unitPrice, null);
});

test("canShowVerifiedSavings requires both options verified and full quantity", () => {
  assert.equal(
    canShowVerifiedSavings({
      requestedQuantity: 10,
      singleVendorOption: { costVerified: false, totalCost: 2370 },
      multiVendorPlan: { costVerified: true, totalAllocatedQuantity: 10, totalCost: 2290 },
    }),
    false
  );

  assert.equal(
    canShowVerifiedSavings({
      requestedQuantity: 10,
      singleVendorOption: { costVerified: true, totalCost: 2370 },
      multiVendorPlan: { costVerified: true, totalAllocatedQuantity: 8, totalCost: 2290 },
    }),
    false
  );

  assert.equal(
    canShowVerifiedSavings({
      requestedQuantity: 10,
      singleVendorOption: { costVerified: true, totalCost: 2370 },
      multiVendorPlan: { costVerified: true, totalAllocatedQuantity: 10, totalCost: 2290 },
    }),
    true
  );
});
