# 0060 Eight colours for marks

- Status: Accepted
- Date: 2026-12-31
- Source: [Calendar's specification](../apps/calendar/spec.md#changes-to-shared-modules),
  which the owner approved: eight mark colours by name, each with a value
  for the light and the dark theme, at least 3:1 on every background, only
  for marks, never for text, with their values in a decision record.
  Claude proposed the values. The owner agrees to them by merging the pull
  request that adds this record.

## Context

- [ADR 0017](0017-design-system-tokens.md) fixes the palette. It has one
  accent and three status colours, all made for text. A calendar needs a
  colour that tells it from seven others at a glance.
- A calendar is stored with a number from 0 to 7, not with a colour value
  ([table `calendar`](../apps/calendar/spec.md#table-calendar)). So a value
  can change later without a change of the data, but a name can't change
  its place.
- A mark is small: 6 dp under a day of the month grid, 12 dp in a row. It
  is a graphic that carries meaning, so WCAG 2.2 asks for 3:1 against what
  is behind it.
- Many people do not see all colours apart. No set of eight colours stays
  clearly apart for everyone.

## Decision

1. The palette gets eight colours for marks:

   | `colour` | `ShkMark` | Light | Dark |
   |---|---|---|---|
   | 0 | `Teal` | `#00695C` | `#5FD6C2` |
   | 1 | `Blue` | `#1F5FD1` | `#78AAFC` |
   | 2 | `Purple` | `#6A1B9A` | `#AC6BF7` |
   | 3 | `Pink` | `#C2188B` | `#F06AB8` |
   | 4 | `Red` | `#BA1A1A` | `#E93D2B` |
   | 5 | `Orange` | `#C96200` | `#F2A34B` |
   | 6 | `Green` | `#388E3C` | `#9BE85A` |
   | 7 | `Grey` | `#3F4244` | `#868B8A` |

2. Teal is the accent of its theme. The first calendar then looks like the
   rest of the app.
3. Each colour is at least 3:1 on `background`, `surface` and
   `surfaceHigh`. The lowest is orange on `surfaceHigh` in the light theme,
   3.29:1. In the dark theme it is red on `surfaceHigh`, 4.26:1. The unit
   test of the tokens checks every pair.
4. They are only for marks: the dot of a list item, of a radio button and
   of a day in the month grid. Never for text, a fill or a line.
5. A colour is never the only sign. The words beside a mark say what it
   stands for, and each choice of a colour has its name.
6. An app names a mark, `ShkMark.Blue`, and a component draws it. Only the
   Catalog reads the value, to show it.
7. The values come from a search for colours that are far apart, both as
   most people see them and as they look with each of the three kinds of
   colour blindness, while each still looks like its name. Distances were
   measured in the colour space OKLab, and the colour blindness was
   worked out with the model of Machado and others (2009). The values
   differ in lightness as well as in hue.

## Options rejected

- **The status colours, as marks.** Red would look like an error, and
  there are only three.
- **One value for both themes.** A colour with 3:1 on white and on black
  has little room: all eight would be equally light, and harder to tell
  apart.
- **A free choice of colour.** Its contrast could not be checked, and two
  calendars could look alike without anyone noticing.

## Consequences

- Some pairs stay close for people who see red and green alike: orange
  and green, in the light theme also red and green, and in the dark theme
  also pink and grey. Point 5 is what helps them.
- The light grey is dark, close to black. A lighter one would look like
  teal to some of them. It is still the closest to teal in the light theme
  for everyone else.
- To change a value or add a colour needs the owner and a new record, as
  for every colour of [ADR 0017](0017-design-system-tokens.md).
- How to use the marks is in
  [design-system.md](../development/design-system.md#marks).
