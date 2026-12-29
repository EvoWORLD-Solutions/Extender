# same question as binderver.c (BINDER_VERSION ioctl), when there is no compiler
my $req = (3<<30)|(4<<16)|(ord('b')<<8)|9;   # _IOWR('b', 9, signed long) on 32-bit
for my $dev (@ARGV ? @ARGV : ('/dev/binder')) {
    open(my $f, '+<', $dev) or do { print "$dev: open: $!\n"; next };
    my $buf = pack('l', -1);
    my $r = ioctl($f, $req, $buf);
    if (!defined $r) { print "$dev: BINDER_VERSION: $!\n"; next }
    printf "%s: protocol version %d (ioctl=0x%x)\n", $dev, unpack('l', $buf), $req;
}
