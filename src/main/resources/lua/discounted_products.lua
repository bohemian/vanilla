-- discounted_products.lua
--
-- Finds products whose current price is at least ARGV[1]% below their peak
-- price in the 6-month window ending at ARGV[2], computed entirely from the
-- Valkey cache with a single roundtrip.
--
-- ARGV[1] minDiscountPercent  integer   minimum discount threshold (e.g. 10)
-- ARGV[2] windowEnd           integer   window end as UTC epoch-seconds
-- ARGV[3] windowStart         integer   window start as UTC epoch-seconds (windowEnd - 6 months)
--
-- Returns a flat list: [code, currentPriceCents, peakPriceCents, discountPercent, ...]
--          ordered by discountPercent DESC.
--
-- Key layout (must match PriceHistoryCacheService):
--   product:codes             SET    — every product code
--   price:<code>              STRING — current price in cents
--   price_history:<code>      ZSET   — closed price periods; score = ended_at epoch-seconds;
--                                      member = JSON {"priceCents":N,"startedAt":"…","endedAt":"…"}

local minDiscount = tonumber(ARGV[1])
local windowEnd   = tonumber(ARGV[2])
local windowStart = tonumber(ARGV[3])

local codes = redis.call('SMEMBERS', 'product:codes')
local results = {}

for _, code in ipairs(codes) do
    local currentPriceStr = redis.call('GET', 'price:' .. code)
    if currentPriceStr then
        local currentPrice = tonumber(currentPriceStr)

        -- Retrieve closed periods whose ended_at falls in the 6-month window.
        local periods = redis.call('ZRANGEBYSCORE',
                                   'price_history:' .. code,
                                   windowStart, windowEnd)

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

-- Sort descending by discountPercent.
table.sort(results, function(a, b) return a[4] > b[4] end)

-- Flatten to a plain string list for the Redis protocol return value.
local flat = {}
for _, r in ipairs(results) do
    flat[#flat + 1] = r[1]            -- code
    flat[#flat + 1] = tostring(r[2])  -- currentPriceCents
    flat[#flat + 1] = tostring(r[3])  -- peakPriceCents
    flat[#flat + 1] = tostring(r[4])  -- discountPercent
end

return flat
