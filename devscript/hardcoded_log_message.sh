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
    next unless index($match, q{"}) >= 0;

    my $line = 1 + (substr($_, 0, $-[0]) =~ tr/\n/\n/);
    print "$ARGV:$line:\n$match\n\n";
}
' {} +
