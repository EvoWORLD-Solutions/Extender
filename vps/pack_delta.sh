#!/bin/bash
# pack_delta.sh: pack tree same as pack_fw.sh, then only files different from ~/phone.sha1 (made on phone by
# tools/update_fw.sh) as ~/delta.tgz. files that should go away are listed, not removed
bash ~/pack_fw.sh > ~/pack.log 2>&1; grep -E "^MISSING" ~/pack.log; tail -1 ~/pack.log | grep PACK_FW_OK || exit 1
cd ~/packfw && find system apex -type f | sort | xargs -d '\n' sha1sum | sed 's/ \*/  /' | sort > ~/new.sha1
tr -d '\r' < ~/phone.sha1 | sort > ~/old.sha1
comm -23 ~/new.sha1 ~/old.sha1 | cut -c43- > ~/delta.txt
echo "only on the phone:"; comm -13 <(cut -c43- ~/new.sha1 | sort) <(cut -c43- ~/old.sha1 | sort) | grep -v "^system/vendor/" | head
tar czf ~/delta.tgz --owner=0 --group=0 -T ~/delta.txt; wc -l < ~/delta.txt; ls -l ~/delta.tgz; sha1sum ~/delta.tgz
