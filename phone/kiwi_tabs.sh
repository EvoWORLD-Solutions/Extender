# kiwi_tabs.sh: Kiwi must be stopped. close its tabs only if all are test page (our server 127.0.0.1:8099), else touch nothing
D=/data/data/com.kiwibrowser.browser/app_tabs/0
ls $D/tab[0-9]* >/dev/null 2>&1 || exit 0
for f in $D/tab[0-9]*; do grep -q "127.0.0.1:8099" $f || { echo "kiwi_tabs: $f is not a test page, tabs kept"; exit 0; }; done
rm -f $D/*; echo "kiwi_tabs: test tabs closed"
