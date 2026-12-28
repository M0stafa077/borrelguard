local id = ARGV[3]
local FIELDS_PER_CHARGE = 8

local function read_charges()
    local charges = {}
    for i = 8, #ARGV, FIELDS_PER_CHARGE do
        charges[#charges + 1] = {
            limit = ARGV[i],
            window_start = ARGV[i + 1],
            amount = tonumber(ARGV[i + 2]),
            maximum = tonumber(ARGV[i + 3]),
            policy = ARGV[i + 4],
            keep_until = ARGV[i + 5],
            previous_weight = tonumber(ARGV[i + 6]),
            previous_start = ARGV[i + 7],
        }
    end
    return charges
end

local function is_already_paid_for()
    local earlier = find_reservation(id)
    if not earlier then
        return false
    end
    if earlier.state == 'COMMITTED' and now < tonumber(earlier.forget_at) then
        return true
    end
    if earlier.state == 'OPEN' then
        if now < tonumber(earlier.expires_at) then
            return true
        end
        give_back_all(earlier)
    end
    delete_reservation(id)
    return false
end

refund_expired()

if id ~= '' and ARGV[6] == '1' and is_already_paid_for() then
    return { 1 }
end

local charges = read_charges()

for index, charge in ipairs(charges) do
    local current = read_counter(charge.limit, charge.window_start)
    local previous = 0
    if charge.previous_weight > 0 then
        previous = read_counter(charge.limit, charge.previous_start)
    end
    local used = current + math.ceil(previous * charge.previous_weight)
    if used + charge.amount > charge.maximum then
        return { 0, index, whole(current), whole(previous) }
    end
end

local adjustable = {}
for _, charge in ipairs(charges) do
    add_to_counter(charge.limit, charge.window_start, charge.amount, charge.keep_until)
    if charge.policy ~= 'FINAL' then
        adjustable[#adjustable + 1] = charge
    end
end

if id ~= '' then
    save_reservation({
        id = id,
        state = ARGV[7],
        expires_at = ARGV[4],
        forget_at = ARGV[5],
        replayable = ARGV[6],
        charges = adjustable,
    })
end

return { 1 }
