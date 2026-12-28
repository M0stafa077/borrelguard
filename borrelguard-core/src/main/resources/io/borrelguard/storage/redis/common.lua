local refunds_key = KEYS[1]
local key_prefix = ARGV[1]
local now = tonumber(ARGV[2])

local FOREVER = '9223372036854775807'

local function whole(number)
    return string.format('%.0f', number)
end

local function counter_key(limit, window_start)
    return key_prefix .. ':counter:' .. limit .. ':' .. window_start
end

local function reservation_key(id)
    return key_prefix .. ':reservation:' .. id
end

local function read_counter(limit, window_start)
    return tonumber(redis.call('GET', counter_key(limit, window_start)) or '0')
end

local function write_counter(limit, window_start, amount, keep_until)
    local key = counter_key(limit, window_start)
    if amount <= 0 then
        redis.call('DEL', key)
    else
        redis.call('SET', key, whole(amount))
        if keep_until ~= FOREVER then
            redis.call('PEXPIREAT', key, keep_until)
        end
    end
end

local function add_to_counter(limit, window_start, amount, keep_until)
    if amount ~= 0 then
        write_counter(limit, window_start, read_counter(limit, window_start) + amount, keep_until)
    end
end

local function encode_charges(charges)
    local parts = {}
    for _, charge in ipairs(charges) do
        parts[#parts + 1] = table.concat(
            { charge.limit, charge.window_start, whole(charge.amount), charge.policy, charge.keep_until }, '|')
    end
    return table.concat(parts, ';')
end

local function decode_charges(text)
    local charges = {}
    for limit, window_start, amount, policy, keep_until in
        string.gmatch(text, '([^|;]+)|([^|;]+)|([^|;]+)|([^|;]+)|([^|;]+)') do
        charges[#charges + 1] = {
            limit = limit,
            window_start = window_start,
            amount = tonumber(amount),
            policy = policy,
            keep_until = keep_until,
        }
    end
    return charges
end

local function find_reservation(id)
    local fields = redis.call('HMGET', reservation_key(id),
        'state', 'expires_at', 'forget_at', 'replayable', 'charges')
    if not fields[1] then
        return nil
    end
    return {
        id = id,
        state = fields[1],
        expires_at = fields[2],
        forget_at = fields[3],
        replayable = fields[4],
        charges = decode_charges(fields[5]),
    }
end

local function is_refundable(charge)
    return charge.policy == 'REFUND_ON_EXPIRY' and charge.amount > 0
end

local function needs_refund(reservation)
    if reservation.state ~= 'OPEN' then
        return false
    end
    for _, charge in ipairs(reservation.charges) do
        if is_refundable(charge) then
            return true
        end
    end
    return false
end

local function delete_reservation(id)
    redis.call('DEL', reservation_key(id))
    redis.call('ZREM', refunds_key, id)
end

local function save_reservation(reservation)
    local key = reservation_key(reservation.id)
    redis.call('HSET', key,
        'state', reservation.state,
        'expires_at', reservation.expires_at,
        'forget_at', reservation.forget_at,
        'replayable', reservation.replayable,
        'charges', encode_charges(reservation.charges))
    if needs_refund(reservation) then
        redis.call('PERSIST', key)
        redis.call('ZADD', refunds_key, reservation.expires_at, reservation.id)
    else
        redis.call('PEXPIREAT', key, reservation.forget_at)
        redis.call('ZREM', refunds_key, reservation.id)
    end
end

local function finish(reservation, state)
    reservation.state = state
    if reservation.replayable == '1' then
        save_reservation(reservation)
    else
        delete_reservation(reservation.id)
    end
end

local function change_charge(charge, new_amount)
    add_to_counter(charge.limit, charge.window_start, new_amount - charge.amount, charge.keep_until)
    charge.amount = new_amount
end

local function give_back_all(reservation)
    for _, charge in ipairs(reservation.charges) do
        change_charge(charge, 0)
    end
end

local function refund_expired()
    for _, id in ipairs(redis.call('ZRANGEBYSCORE', refunds_key, '-inf', now)) do
        local reservation = find_reservation(id)
        if reservation then
            for _, charge in ipairs(reservation.charges) do
                if is_refundable(charge) then
                    change_charge(charge, 0)
                end
            end
            save_reservation(reservation)
        else
            redis.call('ZREM', refunds_key, id)
        end
    end
end
