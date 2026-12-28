for i = 3, #ARGV, 5 do
    local limit, window_start, mode = ARGV[i], ARGV[i + 1], ARGV[i + 2]
    local amount, keep_until = tonumber(ARGV[i + 3]), ARGV[i + 4]
    if mode == 'SET' then
        write_counter(limit, window_start, amount, keep_until)
    else
        add_to_counter(limit, window_start, amount, keep_until)
    end
end

return { 1 }
