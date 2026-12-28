local reservation = find_reservation(ARGV[3])

if reservation and reservation.state == 'OPEN' then
    give_back_all(reservation)
    finish(reservation, 'RELEASED')
end

return { 1 }
