refund_expired()

local amounts = {}
for i = 3, #ARGV, 2 do
    amounts[#amounts + 1] = whole(read_counter(ARGV[i], ARGV[i + 1]))
end

return amounts
