-- What oc-run puts on the computer's EEPROM. In front of this go its locals: source, bare and arguments.
-- What the script prints goes to one file on the computer's tmpfs and how it ended to another, and Marionette reads
-- both from outside.
local component, computer, invoke = component, computer, component.invoke
local pull, tmp = computer.pullSignal, computer.tmpAddress()
local left, out = 40000, nil
local held, size, written = {}, 0, -1

local function flush()
  if size == 0 then return end
  out = out or invoke(tmp, "open", "marionette-out", "w")
  local text = table.concat(held)
  held, size, written = {}, 0, computer.uptime()
  invoke(tmp, "write", out, text)
end

-- A write costs a good part of a tick, so what's printed within one goes out together. Anything that lets time pass
-- writes it first, or a script that's stopped while it waits would lose its last lines
local shutdown = computer.shutdown
computer.pullSignal = function(...)
  flush()
  return pull(...)
end
computer.shutdown = function(...)
  flush()
  shutdown(...)
end

local function emit(text)
  if left <= 0 then return end
  if #text > left then text = text:sub(1, left) .. "\n(the rest of the output is left out)" end
  left = left - #text
  held[#held + 1], size = text, size + #text
  if size > 1500 or computer.uptime() ~= written then flush() end
end

local function quote(text)
  return '"' .. text:gsub('[%c"\\]', function(c) return ("\\u%04x"):format(c:byte()) end) .. '"'
end

local function json(value, depth)
  local kind = type(value)
  if kind == "nil" then return "null" end
  if kind == "boolean" then return tostring(value) end
  if kind == "number" then
    if value ~= value or value == math.huge or value == -math.huge then return quote(tostring(value)) end
    return value % 1 == 0 and math.abs(value) < 1e15 and ("%.0f"):format(value) or ("%.17g"):format(value)
  end
  if kind ~= "table" or depth > 8 then return quote(tostring(value)) end
  local count, parts = 0, {}
  for _ in pairs(value) do count = count + 1 end
  if count == #value then
    for i = 1, count do parts[i] = json(value[i], depth + 1) end
    return "[" .. table.concat(parts, ",") .. "]"
  end
  for k, v in pairs(value) do parts[#parts + 1] = quote(tostring(k)) .. ":" .. json(v, depth + 1) end
  return "{" .. table.concat(parts, ",") .. "}"
end

local function finish(ok, ...)
  flush()
  local values, parts, reply = table.pack(...), {}, nil
  if ok then
    for i = 1, values.n do parts[i] = json(values[i], 1) end
    reply = '{"ok":true,"result":[' .. table.concat(parts, ",") .. "]}"
    if #reply > 20000 then
      reply = '{"ok":false,"error":"the script returned more than 20000 bytes, print the part you need"}'
    end
  else
    reply = '{"ok":false,"error":' .. quote(tostring(values[1]):sub(1, 8000)) .. "}"
  end
  local file = invoke(tmp, "open", "marionette-done", "w")
  invoke(tmp, "write", file, reply)
  invoke(tmp, "close", file)
  -- Marionette switches it off. Doing that here would take the files with it
  while true do pull(1) end
end

local function run()
  local script, problem = load(source, "=script", "t", _G)
  if not script then finish(false, problem) end
  local exit
  local ended = table.pack(xpcall(script, function(e)
    if type(e) == "table" and e.reason == "terminated" then exit = e end
    return debug.traceback(type(e) == "table" and json(e, 1) or tostring(e), 2)
  end, table.unpack(arguments, 1, arguments.n)))
  if exit then
    local code = exit.code
    if code == nil or code == true or code == 0 then finish(true) end
    finish(false, "os.exit(" .. tostring(code) .. ")")
  end
  finish(table.unpack(ended, 1, ended.n))
end

if bare then
  print = function(...)
    local values = table.pack(...)
    for i = 1, values.n do values[i] = tostring(values[i]) end
    emit(table.concat(values, "\t") .. "\n")
  end
  run()
end

-- OpenOS up to where it would open a shell, from the computer's own disk before the floppy oc-run may have lent it
local disk
for address in component.list("filesystem") do
  if address ~= tmp and invoke(address, "exists", "/lib/core/boot.lua")
    and (not disk or invoke(disk, "isReadOnly")) then disk = address end
end
if not disk then finish(false, "no disk in the computer has OpenOS on it") end
computer.getBootAddress = function() return disk end
computer.setBootAddress = function() end
local function raw(path)
  local file, text = assert(invoke(disk, "open", path)), ""
  repeat
    local data = invoke(disk, "read", file, math.huge)
    text = text .. (data or "")
  until not data
  invoke(disk, "close", file)
  return load(text, "=" .. path, "bt", _G)
end
local booted, problem = xpcall(raw("/lib/core/boot.lua"), debug.traceback, raw)
if not booted then finish(false, "OpenOS didn't boot: " .. tostring(problem)) end

local function stream(write)
  local file = require("buffer").new("w", { write = write, close = function() end })
  file:setvbuf("no")
  return file
end
-- The profile sets the paths and aliases a shell has, and prints a greeting
io.output(stream(function() return true end))
require("shell").prime()
pcall(dofile, "/etc/profile.lua")
-- So what's on the screen at the end is the script's
local tty = require("tty")
if tty.isAvailable() then tty.clear() end
local printed = stream(function(_, text) emit(text) return true end)
io.output(printed)
io.error(printed)
run()
