import { canShowVerifiedSavings } from "../utils/procurementUiUtils";

function CostStatusBadge({ verified }) {
  if (verified) {
    return (
      <span className="inline-flex items-center gap-1 rounded-full border border-[#99f6e4] bg-[#f0fdfa] px-2.5 py-0.5 text-[11px] font-bold text-[#0f766e]">
        <span className="h-1.5 w-1.5 rounded-full bg-[#14b8a6]" />
        Cost Verified
      </span>
    );
  }
  return (
    <span className="inline-flex items-center gap-1 rounded-full border border-amber-200 bg-amber-50 px-2.5 py-0.5 text-[11px] font-bold text-amber-800">
      <span className="h-1.5 w-1.5 rounded-full bg-amber-500" />
      Unverified (Missing Shipping / Tax / Stock)
    </span>
  );
}

function CostRow({ label, value, muted = false, strong = false }) {
  return (
    <div className="flex items-center justify-between gap-3 py-1 text-xs">
      <span className={strong ? "font-bold text-slate-800" : "font-medium text-slate-500"}>
        {label}
      </span>
      <span
        className={`tabular-nums ${
          strong
            ? "text-sm font-extrabold text-slate-900"
            : muted
              ? "font-semibold text-amber-700"
              : "font-bold text-slate-800"
        }`}
      >
        {value}
      </span>
    </div>
  );
}

export default function ProcurementSummarySection({ summary, formatPrice }) {
  if (!summary) return null;

  const single = summary.singleVendorOption;
  const multi = summary.multiVendorPlan;
  if (!single && !multi && summary.exactMatchCount === 0 && summary.compatibleAlternativeCount === 0) {
    return null;
  }

  const showVerifiedSavings = canShowVerifiedSavings(summary);
  const savingsAmount = showVerifiedSavings
    ? single.totalCost - multi.totalCost
    : null;

  const formatShipping = (shippingCost, currency) => {
    if (shippingCost == null) return "UNKNOWN";
    if (Number(shippingCost) === 0) return "Free";
    return formatPrice(shippingCost, currency);
  };

  const formatTax = (taxAmount, taxInclusive, currency) => {
    if (taxInclusive) return "Included";
    if (taxAmount == null) return "UNKNOWN";
    return formatPrice(taxAmount, currency);
  };

  return (
    <section
      aria-label="Procurement Comparison Summary"
      className="mb-6 rounded-2xl border border-slate-200/90 bg-white p-5 shadow-[0_4px_16px_rgba(15,23,42,0.04)]"
    >
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-100 pb-3.5">
        <div>
          <h3 className="text-base font-extrabold tracking-tight text-slate-900">
            Procurement Cost &amp; Vendor Comparison
          </h3>
          <p className="mt-0.5 text-xs font-medium text-slate-500">
            Requested Qty: <span className="font-bold text-slate-800">{summary.requestedQuantity}</span>
            {" · "}
            Exact Matches: <span className="font-bold text-[#0f766e]">{summary.exactMatchCount}</span>
            {" · "}
            Compatible Alternatives: <span className="font-bold text-slate-700">{summary.compatibleAlternativeCount}</span>
            {summary.incompatibleCount > 0 && (
              <>
                {" · "}
                Incompatible Filtered: <span className="font-bold text-rose-600">{summary.incompatibleCount}</span>
              </>
            )}
          </p>
        </div>

        {showVerifiedSavings && (
          <span className="inline-flex items-center gap-1.5 rounded-full bg-[#14b8a6] px-3 py-1 text-xs font-bold text-white shadow-xs">
            Verified Multi-Vendor Savings: {formatPrice(savingsAmount, multi.currency)}
          </span>
        )}
      </div>

      {(single || multi) && (
        <div className="mt-4 grid gap-4 lg:grid-cols-2">
          {single && (
            <div className="flex flex-col justify-between rounded-xl border border-slate-200 bg-slate-50/60 p-4">
              <div>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-xs font-extrabold uppercase tracking-wider text-[#0f766e]">
                    Single-Vendor Option
                  </span>
                  <CostStatusBadge verified={single.costVerified} />
                </div>

                <p className="mt-2 text-sm font-bold text-slate-900 line-clamp-2">
                  {single.productName}
                </p>
                <p className="mt-1 text-xs font-semibold text-slate-600">
                  Seller:{" "}
                  <span className={single.sellerName === "UNKNOWN" ? "font-bold text-amber-700" : "font-bold text-slate-800"}>
                    {single.sellerName}
                  </span>
                  {" · "}Marketplace: <span className="font-bold text-slate-700">{single.marketplace}</span>
                  {single.minimumOrderQty != null && ` · MOQ: ${single.minimumOrderQty}`}
                </p>
              </div>

              <div className="mt-3 border-t border-slate-200/80 pt-2.5">
                <CostRow label="Unit Price" value={formatPrice(single.unitPrice, single.currency)} />
                <CostRow label="Product Subtotal" value={formatPrice(single.productSubtotal, single.currency)} />
                <CostRow
                  label="Shipping"
                  value={formatShipping(single.shippingCost, single.currency)}
                  muted={single.shippingCost == null}
                />
                <CostRow
                  label="Tax"
                  value={formatTax(single.taxAmount, single.taxInclusive, single.currency)}
                  muted={!single.taxInclusive && single.taxAmount == null}
                />
                <div className="mt-1 border-t border-slate-200 pt-1.5">
                  <CostRow
                    label={single.costVerified ? "Confirmed Total Cost" : "Estimated Subtotal (Unverified)"}
                    value={formatPrice(single.totalCost, single.currency)}
                    strong
                  />
                </div>
              </div>
            </div>
          )}

          {multi && (
            <div className="flex flex-col justify-between rounded-xl border border-[#99f6e4] bg-[#f0fdfa]/45 p-4">
              <div>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-xs font-extrabold uppercase tracking-wider text-[#0f766e]">
                    Multi-Vendor Plan ({multi.totalAllocatedQuantity}/{summary.requestedQuantity} units)
                  </span>
                  <CostStatusBadge verified={multi.costVerified} />
                </div>

                <div className="mt-2.5 space-y-1.5">
                  {(multi.allocations || []).map((alloc, idx) => (
                    <div
                      key={`${alloc.sellerName}-${idx}`}
                      className="flex items-center justify-between gap-2 rounded-lg border border-slate-200/80 bg-white px-3 py-1.5 text-xs"
                    >
                      <div className="min-w-0">
                        <p className="truncate font-bold text-slate-800">
                          {alloc.sellerName} <span className="font-medium text-slate-500">({alloc.marketplace})</span>
                        </p>
                        <p className="text-[11px] font-medium text-slate-500">
                          Qty: <span className="font-bold text-slate-700">{alloc.allocatedQuantity}</span> × {formatPrice(alloc.unitPrice, alloc.currency)}
                        </p>
                      </div>
                      <span className="shrink-0 font-extrabold tabular-nums text-slate-900">
                        {formatPrice(alloc.subtotal, alloc.currency)}
                      </span>
                    </div>
                  ))}
                </div>
              </div>

              <div className="mt-3 border-t border-[#99f6e4]/70 pt-2.5">
                <CostRow label="Product Subtotal" value={formatPrice(multi.productSubtotal, multi.currency)} />
                <CostRow
                  label="Shipping"
                  value={formatShipping(multi.shippingCost, multi.currency)}
                  muted={multi.shippingCost == null}
                />
                <CostRow
                  label="Tax"
                  value={formatTax(multi.taxAmount, false, multi.currency)}
                  muted={multi.taxAmount == null}
                />
                <div className="mt-1 border-t border-[#99f6e4]/70 pt-1.5">
                  <CostRow
                    label={multi.costVerified ? "Confirmed Combined Total" : "Estimated Combined Subtotal (Unverified)"}
                    value={formatPrice(multi.totalCost, multi.currency)}
                    strong
                  />
                </div>
                <p className="mt-1.5 text-[11px] font-medium text-slate-600">
                  {multi.notes}
                </p>
              </div>
            </div>
          )}
        </div>
      )}
    </section>
  );
}
