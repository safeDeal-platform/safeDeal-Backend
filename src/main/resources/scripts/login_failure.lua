local count = redis.call('INCR', KEYS[1])
redis.call('EXPIRE', KEYS[1], ARGV[1])

local threshold = tonumber(ARGV[2])
if count >= threshold then
    local steps = count - threshold
    local seconds = math.min(tonumber(ARGV[3]) * (2 ^ steps), tonumber(ARGV[4]))
    redis.call('SET', KEYS[2], '1', 'EX', math.floor(seconds))
end
return count
