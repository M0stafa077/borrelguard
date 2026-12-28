local refusal = redis.call('HGET', KEYS[1], ARGV[1])
return refusal and { refusal } or {}
