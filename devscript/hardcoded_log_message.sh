#!/bin/sh

find "${1:-.}" -type f -name '*.kt' -exec perl -0777 -ne '
my $pattern = qr{
    \bappendLog\s*
    (?<call>
        \(
        (?:
              [^()"\x27`/]+
            | """ .*? """
            | " (?: \\. | [^"\\] )* "
            | \x27 (?: \\. | [^\x27\\] )* \x27
            | ` [^`]* `
            | // [^\n]*
            | /\* .*? \*/
            | /
            | (?&call)
        )*
        \)
    )
}sx;

while (/$pattern/g) {
    my $match = $&;
    my $start = $-[0];
    my $arguments = substr($match, index($match, "(") + 1);
    my $depth = 0;
    my $has_literal = 0;
    while ($arguments =~ m!(
          """ .*? """
        | " (?: \\. | [^"\\] )* "
        | \x27 (?: \\. | [^\x27\\] )* \x27
        | // [^\n]*
        | /\* .*? \*/
        | [(){}]
    )!sgx) {
        my $token = $1;
        if ($token eq "(" || $token eq "{") { $depth++; }
        elsif ($token eq ")" || $token eq "}") {
            last if $depth == 0;
            $depth--;
        }
        elsif ($depth == 0 && $token =~ /^"/) {
            $has_literal = 1;
            last;
        }
    }
    next unless $has_literal;

    my $line = 1 + (substr($_, 0, $start) =~ tr/\n/\n/);
    print "$ARGV:$line:\n$match\n\n";
}
' {} +
