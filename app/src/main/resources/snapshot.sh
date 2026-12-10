# Inputs (prepended): T=target, KNOWN=history size at the last sync, PREV=hash of the last sync,
# ROWS=fewest history rows to fetch, MAX=most history rows to fetch.
# Prints "=" when nothing changed, otherwise "<rows of history requested> <hash>" followed by
# Pane metadata, then the captured rows (history window, then the visible screen).
# display alone prints a blank line for a missing target, so has-session makes it fail with tmux's message.
set -e
info=$(tmux -u has-session -t "$T" \; display -p -t "$T" '#{pane_id} #{history_size} #{alternate_on}')
set -- $info
pane=$1
# A full history rotates without growing, which ROWS has to cover.
k=$(( $2 - KNOWN + 20 ))
[ "$k" -lt "$ROWS" ] && k=$ROWS
[ "$k" -gt "$MAX" ] && k=$MAX
# Behind the alternate screen the history can't grow, and tmux clips it on resize until the screen leaves.
[ "$3" = 1 ] && k=0
format='#{history_size} #{history_limit} #{pane_height} #{pane_width} #{alternate_on} #{pane_id} #{cursor_x} #{cursor_y} #{cursor_flag} #{pane_in_mode} #{pane_current_command}'
out=$(tmux -u display -p -t "$pane" "$format" \; capture-pane -p -e -t "$pane" -S "-$k")
h=$(printf '%s' "$out" | cksum)
if [ "$h" = "$PREV" ]; then echo "="; else echo "$k $h"; printf '%s\n' "$out"; fi
