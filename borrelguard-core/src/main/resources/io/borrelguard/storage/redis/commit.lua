local reservation = find_reservation(ARGV[3])

if reservation and reservation.state ~= 'COMMITTED' then
    local actual_amounts = {}
    for i = 4, #ARGV, 2 do
        actual_amounts[ARGV[i]] = tonumber(ARGV[i + 1])
    end
    for _, charge in ipairs(reservation.charges) do
        change_charge(charge, actual_amounts[charge.limit] or charge.amount)
    end
    finish(reservation, 'COMMITTED')
end

return { 1 }
