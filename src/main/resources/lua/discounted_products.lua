-- discounted_products.lua
--
-- Finds products whose current price is at least ARGV[1]% below their peak
-- price in a rolling 6-month window, computed entirely from the Valkey cache
-- in a single roundtrip.
--
-- ARGV[1] minDiscountPercent  integer   minimum discount threshold (e.g. 10)
-- ARGV[2] windowStart         integer   window start as UTC epoch-seconds (now - 6 months);
--                                       omit or pass 0 to include all history (uses -inf)
-- ARGV[3] statuses            string    comma-separated status whitelist (e.g. "ACTIVE,PENDING");
--                                       omit or pass "" to default to "ACTIVE" only
--
-- Returns a flat list: [code, currentPriceCents, peakPriceCents, discountPercent, ...]
--          ordered by discountPercent DESC.
--
-- Key layout (must match PriceHistoryCacheService):
--   product:codes             SET    — every product code
--   price:<code>              STRING — current price in cents
--   status:<code>             STRING — product status (e.g. ACTIVE, DELETED); absent → ACTIVE
--   price_history:<code>      ZSET   — closed price periods; score = ended_at epoch-seconds;
--                                      member = JSON {"priceCents":N,"startedAt":"…","endedAt":"…"}
--
-- Note: 'cache' is a local alias for the runtime-provided 'redis' global.
local cache = redis

local minDiscount = tonumber(ARGV[1])
local rawStart    = tonumber(ARGV[2])
local windowStart = (rawStart and rawStart ~= 0) and rawStart or '-inf'

-- Parse status filter: comma-separated list in ARGV[3]; empty or absent → {"ACTIVE"}.
local rawStatuses = ARGV[3] or ''
local statusFilter = {}
if rawStatuses == '' then
    statusFilter['ACTIVE'] = true
else
    for s in string.gmatch(rawStatuses, '[^,]+') do
        statusFilter[s] = true
    end
end

local codes = cache.call('SMEMBERS', 'product:codes')
local results = {}

for _, code in ipairs(codes) do
    -- Filter by status first (cheap); absent key defaults to ACTIVE.
    local productStatus = cache.call('GET', 'status:' .. code)
    if not productStatus then productStatus = 'ACTIVE' end
    if statusFilter[productStatus] then
        local currentPriceStr = cache.call('GET', 'price:' .. code)
        if currentPriceStr then
            local currentPrice = tonumber(currentPriceStr)

            -- Retrieve closed periods that ended on or after the window start.
            local periods = cache.call('ZRANGEBYSCORE',
                                       'price_history:' .. code,
                                       windowStart, '+inf')

            -- Find the peak (highest) price among those periods.
            local peakPrice = 0
            for _, periodJson in ipairs(periods) do
                local pc = tonumber(string.match(periodJson, '"priceCents":(%d+)'))
                if pc and pc > peakPrice then
                    peakPrice = pc
                end
            end

            -- Include only products currently cheaper than their window peak.
            if peakPrice > currentPrice then
                -- Round to nearest integer percent, matching the SQL ROUND() behaviour.
                local discountPct = math.floor(
                    (peakPrice - currentPrice) * 100.0 / peakPrice + 0.5)
                if discountPct >= minDiscount then
                    results[#results + 1] = {code, currentPrice, peakPrice, discountPct}
                end
            end
        end
    end
end

-- Sort descending by discountPercent.
table.sort(results, function(a, b) return a[4] > b[4] end)

-- Flatten to a plain string list for the Valkey protocol return value.
local flat = {}
for _, r in ipairs(results) do
    flat[#flat + 1] = r[1]            -- code
    flat[#flat + 1] = tostring(r[2])  -- currentPriceCents
    flat[#flat + 1] = tostring(r[3])  -- peakPriceCents
    flat[#flat + 1] = tostring(r[4])  -- discountPercent
end

return flat
