#!/bin/bash
# unlock SSH key once (memory only, 12 hours). run in Terminal panel, user type the passphrase
export SSH_AUTH_SOCK="$HOME/.ssh/compat10-agent.sock"
ssh-add -l >/dev/null 2>&1
if [ $? = 2 ]; then rm -f "$SSH_AUTH_SOCK"; ssh-agent -a "$SSH_AUTH_SOCK" >/dev/null; fi
until ssh-add -l 2>/dev/null | grep -qi ed25519; do
  echo "Type your key passphrase, then Enter (nothing shows while typing). Ctrl-C to stop."
  ssh-add -t 12h "$HOME/.ssh/id_ed25519"
  sleep 1
done
echo "LOGIN_OK: no passphrase needed for 12 hours"
