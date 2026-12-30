# Fonts

`roboto.face` is Roboto Regular 2.138 (Apache License 2.0) from
[`wall-fonts`](../../../../design-server/src/main/resources/wall-fonts), as 1-bit pictures of its
Latin characters in the sizes that designs use at scales of 1, 1.5 and 2. The player's repository has
the tool that makes it:

```sh
tools/typeface.py Roboto-Regular.ttf 400 \
  12,13,14,15,16,17,18,20,22,24,26,28,30,32,34,36,40,42,44,48,56,64 \
  roboto.face --line 1
```

A line is as high as the letters' size, as with the plain font, so cards are about as tall.
