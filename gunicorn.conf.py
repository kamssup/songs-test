"""gunicorn settings for Songs. gunicorn reads this file from the working directory, and ATS uses it instead of its own
defaults when the app ships one (ATS still sets the port and the log files on the command line).

One worker with threads, never several sync workers:
- Every open player keeps a live stream (/api/realtime) open. A sync worker serves one request at a time, so each stream
  held a whole worker until gunicorn killed it at the timeout ("WORKER TIMEOUT", hundreds a day on 5 sync workers) and
  the other requests waited behind it.
- Each player's changes are saved one at a time inside a process (see INSTALL.md), so two workers could save over each
  other's changes.
"""

workers = 1
worker_class = "gthread"
threads = 32            # each open player holds one thread for its live stream; the rest serve requests
timeout = 120           # with threads this only catches a stuck worker, not a long request
graceful_timeout = 10   # streams never end by themselves: don't wait long for them at a restart
keepalive = 5
# No max_requests: recycling the only worker would drop every open stream at once.

# gunicorn 24+ opens a control socket in ~/.gunicorn, which the service can't write (ProtectHome=read-only): it logged
# "Control server error: Read-only file system" at every worker start. Songs doesn't use it. Older gunicorn ignores this.
control_socket_disable = True
