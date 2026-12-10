# AALP — where things stand (2026-12-03)

Written to pick up cold in a new session. Read **Start here** below,
then `PILOT-LESSONS-PLAN.org` (the pilot, its decisions and status) and
`LESSON-REPORTING-DESIGN.org` (reporting and the capstone). Older
sections follow, newest first.

## Start here (next session)

### Session of 2026-12-04 — wording, the entry panel, the capstone's forecast (read this first)

Continues the section below. `STOCK-AS-CAPACITY.org` has decisions
35-37. Commits `92c279a`, `ca53e05`, `ae88941`, then the small fixes.

- **Wording Matt asked for on 2026-12-08/09** (read and approved in
  chat): no "what moved" or "moves nothing" in the lessons; exchanges
  are said as provided and received, loans included. A forecast is
  about the future, so no transaction has occurred. The return passage
  in Reporting sets the accountant's reason beside the record's. "provide
  them to customers as they are", not "sell them". The sentence saying
  **allows** "sits out" of a service purchase is gone. Left alone:
  "value moves between your own asset accounts" in Production.

- **The English follows the chain** (decision 35): `fulfills`, never
  "keeps"; `consumes`, never "uses up"; `provides`, not "sells on".
  The report chip is "it fulfills an expectation to provide the goods,
  or with none made, is allowed by a stock to provide them" (its kind
  is still `"keeps"`, because recorded compositions hold that key).
  Older prose that glosses `fulfills` as keeping a promise is unchanged.
- **Entry panel** (decision 36, `je_derive.clj` `position-texts`): the
  account explanations reason from what the thing allows. The third
  `allows` choice does not offer the thing received as its own input;
  `chain/stock-allowance?` reads a record that says so as a stock.
- **Capstone** (decision 37): T02 and T08 write a forecast (`expects`
  to provide, $9.50 and $11 each; Lot-A is given at $9), checked in
  `capstone/judge` by what it says since it moves nothing. A sale that
  names a batch with a forecast has `fulfills` put into the entry by
  the builder (`state/state-fulfilment!`, from `:fulfilment` in the
  derive-je response) and `chain/say-fulfilments` puts it in the books
  either way. `:cash-sale` and `:sale-on-credit` accept `fulfills`.
  T09 sells Lot-A at $10 against a $9 forecast: a variance nothing
  reports, left on purpose (Matt: if students see it, that is a lesson).
- **Small fixes**: Level 5 says the useful life is how long the
  equipment's `allows` holds; the printer's practice record no longer
  carries the old `expects consumes` purpose; a sale read by its stock
  says "providing these is allowed by Lot-A" on its record line
  (`reporting/event-summaries`); `study/content/content.json`
  regenerated (`bb study/dump_content.clj`, run on the laptop: choochoo
  has no `bb`).
- **Open**: Matt's reading of the rewritten lesson text; variances; an
  allowance that ends other than by use; a cohort on the revised
  lessons.

### Session of 2026-12-03, late — the lesson revision, first two passes

`STOCK-AS-CAPACITY.org`, "The lesson revision", has the flat forms and
decisions 32-34. Lesson text in Levels 0, 1, 2, 8 and 9 and the
walkthrough was rewritten by Claude and **Matt has not yet read it**;
more revisions are expected.

- **A purchase of goods carries `allows`** where it carried `expects`.
  Builder (`views.cljs`, `render-allows-section`): "Having these allows
  the business to" sell them on as they are (Merchandise) / use them up
  making something (Raw Materials) / make things with it, and still
  have it (Equipment). `chain/complete-stock` fills the item and the
  count from what was received. The four purchase classifications
  require `:allows`; `:expects` is permitted, never required.
- **The forecast is first met in the Reporting lesson** (decision 32).
  `expects` is Level 1 again; the builder offers "sell them for $__
  each" only once Reporting is reached (`forecast-met?`). Lesson 9 has
  a section on the forecast, `fulfills` on a sale, and the return.
- **The chip** (decision 33): "it keeps an expectation to provide the
  goods, or with none made, uses the ability to provide them".
  `readings.clj` gives a sale that names no expectation `:uses-stock
  <batch>`; `:keeps-expectation` is true of both. This inference is
  also what repaired the capstone, whose reports collected nothing
  between `d6d9fe6` and this commit because its sales carry no
  `fulfills`; `reporting-check` now checks the capstone's four figures
  (2,870 / 2,350 / 1,420 / 940).
- **Walkthrough** (decision 34): the shirts and the ink say their own
  `allows`.
- All four oracles pass; JE conformance output is unchanged.
- **Not done**: no graded submission was made in a browser; the
  forecast pane and the walkthrough's new steps have not been clicked
  through; `study/content/content.json` is not regenerated; Level 5's
  useful-life text; whether the capstone's student writes a forecast
  and `fulfills`; the purpose `expects consumes` still in the printer's
  practice record.

### Session of 2026-12-03, night — everything the records supply is linked

Continues the section below; `STOCK-AS-CAPACITY.org` has decisions
26-31, the paper findings and the chains.

- **Engine `ec7210c`** (choochoo's clone pulled): `compute/fulfillment`
  reports how far an expectation is kept. Where the record says how
  much is expected (a number, or the bound a stock puts on the sum of
  an unbound quantity) fulfilments are summed: `:partial` until they
  reach it, with `:expected :kept :withdrawn :remaining`. An event that
  `modifies` the expectation outright withdraws its quantity. Unmeasured
  expectations (the daybook's) behave as before. The paper was checked
  first: one expectation per shirt kept whole (Entry 14); amendment and
  cancellation named, not spelled.
- **Returns** carry flat `:modifies {:action "expects" :event "<batch>/expects"}`
  (full form: `modifies = <id>` outright).
- **Links**: `engine/store-of` runs `chain/link-stocks`, so a flow out
  of a batch that made a stock `is-allowed-by <batch>/allows`.
- **Practice records** (`classification.clj`, `stock-of`, `forecast`):
  purchases and printed batches assert `:allows`; goods for sale expect
  the catalog's `:sell-price` each ($9 blank, $25 printed); the
  reseller record's own sale `fulfills`.
- **`chain/stock-role`**: inventory or raw materials is read from what
  the stock allows, with or without an `expects` beside it. This is
  what lets `expects` leave Level 0.
- `views.cljs`: a stock is not offered as a press in the capacity
  picker; a record line prints "allows: providing these for money, up
  to N" / "allows: using these up, up to N".

**Next: the lesson revision (Matt, 2026-12-03: start now).** Decided:
at Level 0 a purchase of goods carries `allows` in place of the
purpose `expects` (two assertions, never one combined sentence);
`allows` names the account; `expects` is a forecast only (price,
confidence) and arrives with the other expectations; the record adds
`fulfills` to a student's sale from the batch picked; the capstone's
entries follow. Touches the builder (`render-purpose-section`,
`render-allows-section`), the templates' answers
(`classification.clj` ~1560-1680, 3094, 3195), the account rules in
`je_derive.clj`, `tutorials.cljs`, `episodes.cljs`, `capstone.clj`.
Stored pilot ledgers carry the old `expects`: keep reading it.

### Session of 2026-12-03 — stock as capacity; COGS by expectation

Read **`STOCK-AS-CAPACITY.org`** before touching any of this: it holds
Matt's 25 numbered decisions, every chain in the paper's form, AALP's
flat form and the engine's full form, and the open list. What follows
is the short form.

**Cost of goods sold is no longer "goods out to a customer".** Checked
against the Codification (606-10-20, 330-10-20, 705-10) and ACCT 2101
Topics 4-5: GAAP does not define COGS by the customer; a customer and
inventory are both defined by "ordinary activities" / "held for sale".
The record's reading of that is an **expectation kept**: a sale
`fulfills` the expectation to provide the goods that was made when they
were bought. A return to a supplier provides goods and keeps none.

**A stock is a capacity (Matt).** In the two Reporting records each
purchase now asserts two things:
- `:allows {:action "provides" ... :is-restricted-by {:quantity 200}}`:
  the stock. Having the shirts allows providing them for money; each
  event's quantity is open; the *sum* across events is restricted.
- `:expects {:action "provides" ... :receives {:unit "monetary-unit" :each 9}}`:
  the firm means to use that allowance, at a price each. One expected
  price per batch. No deadline.
Each sale carries `:fulfills {:action "expects" :event "Shirts-001/expects"}`.
Whether an expectation is partly or wholly kept is a report, not
something a sale says: `chain/stocks` (allowed / out / kept / open per
batch; what the stocks still allow, at cost, equals ending inventory,
730, and the reporting oracle checks it).

**Code:**
- `chain.clj`: `fulfills` may hold one or several; `kept-promise`
  ignores an expectation; `kept-expectation`, `expectation-id`;
  `stock-allowance?` (a stock allows events that provide or use up the
  thing itself; anything else an `allows` says is a productive
  capacity, read as capital as before); an `expects provides` marks
  goods held for sale only when the event's own allowance is not
  productive (so a salvage expectation on a press is not merchandise);
  `useful-life` (below); `stocks`.
- `je_derive.clj`: the two settle rules fire only for
  `:fulfills {:action "requires"}`.
- `readings.clj`: `:keeps-expectation`; a goods-out event that keeps an
  expectation reads as a customer. The old fallback (goods out, not
  back to the batch's supplier) is still there for records whose sales
  carry no `fulfills`.
- `reporting.clj`: chip "it keeps an expectation to provide the goods"
  (kind `keeps`); accrual revenue and both COGS reports use it in
  place of the customer. "The other party is a customer" still passes
  for COGS on these records, since it collects the same events.
- `classification.clj`: the practice press's useful life is a date
  restriction on its `allows` (`:is-restricted-by {:date ...}`), read by
  `chain/useful-life`; `:useful-life` is gone from the record but still
  read from older ones. Salvage is a separate expectation; none is
  asserted (every press has zero).

**Engine (assertive-engine `1ede90f`, `dffae25`; choochoo's clone
pulled forward from `4fc091b`, 2026-10-07, which it had sat at).** The
AALP adapter now writes every predicted event's flows under `includes`
(`requires`, a purpose `expects`, `allows`); a rate as
`[:multiplies quantity 9]` over an unbound `has-quantity`; a stock's
restriction as `[:<= [:sums quantity] 200]`; a useful life as
`{:date [:< :date d]}`; several fulfilments as a vector under
`modifies`. `model/event.clj` reads a promise's verb and quantity
through `includes`, and keeps a bare count restriction. **When the
engine changes, choochoo's clone has to be pulled too**; it is a
separate checkout (`~/clojure/assertive-engine`).

**Oracles** (run on choochoo): reporting-check ALL AGREE, figures
unchanged; je-conformance identical to the morning's baseline; balance
and served-check clean; engine suite 122 tests.

**Not done, deliberately (Matt: settle everything, then the lessons):**
- The lessons, the practice record's purchases and the capstone are
  unchanged: bare `expects`, no stock `allows`, no `fulfills` on sales,
  nothing on printed shirts. Printed batches are to carry both, priced
  at the catalog's `:sell-price` ($25), and the record is to make the
  `fulfills` link from the batch the student picks.
- How students write `allows` beside `expects`: Claude's
  recommendation is in the org file (two assertions; `allows` names the
  account, `expects` becomes only a forecast); Matt has not decided.
- A sale's flow still `is-allowed-by` the purchase event, not
  `<id>/allows`; to change once every purchase asserts a stock.
- The engine's own fulfilment status is all-or-nothing; where the
  partial report should live is open.
- Lesson 9 and Level 5 text still describe the old readings.
- The 2026-11-10 plan below (step 5, accruals as reports) is untouched.

### Session of 2026-11-19/20 — Matt walking the Reporting lesson

Matt worked through the Reporting lesson (Level 9) in the browser as a
student and edited its text. Everything below is committed; choochoo
and origin agree. **Step 5 of `SELECTION-AND-CALCULATION.org` (accruals
as reports, the plan in the 2026-11-10 entry below) has not been
started** and is still the next block of code work.

**Matt's own text edits** (`tutorials.cljs`, Level 9): section 4,
"Gross Profit", now says a report can be computed from other reports
without selecting events, and that mixing bases "does not meet either
set of criteria".

**Harbor Line's year no longer lets a sloppy report be right by luck.**
Before, nothing went out to anyone but a customer and no money came in
from anyone but a customer during 2026, so leaving out "the other party
is a customer" changed no figure. Matt asked for the record to catch
it rather than explain it. `reporting.clj` `:harbor-line` gained:
- `Return-001` (2026-03-10): 10 shirts from `Shirts-001` back to
  TextileDirect for a $40 refund. Goods out and money in, not a sale.
- `Loan-001` (2026-07-01): $2,000 from Bayside Savings Bank, due
  2028-07-01. Money in, not revenue.
Revenue and COGS figures are unchanged (2,160 / 2,110; 1,180 / 640).
COGS or revenue without the customer now gets a hint naming
`Return-001` / `Loan-001` on the record the student can see.

**Ending inventory = goods received − goods OUT, not goods sold
(decided with Matt 2026-11-19).** A return is a `provides` event like a
sale; what separates them is the counterparty. So a balance reads
*direction only* (in less out, whoever the other party is) and COGS
reads *direction and party* (out, to a customer). Step 6 of the round
is therefore "take COGS, drop the customer, change the date", which is
the lesson. Net purchases was built and then reverted the same session:
it groups a `provides` with `receives` events because both face a
supplier, which is the textbook's grouping, not the record's. The
lesson text names *net purchases* as the textbook's term only.
- `canonical`: `:goods-received` is now `flow goods-in, when to-date`
  (supplier condition dropped; students who keep it still pass on
  Harbor Line). `:goods-sold-to-date` was renamed `:goods-out-to-date`
  (`flow goods-out, when to-date`, no party), category "asset". Same
  rename in `state.cljs` `reporting-steps` and the `views.cljs` tasks.
- Figures: goods received 2,150; goods out 1,420; ending inventory 730
  (agrees with `bc/valued-on-hand`).
- Lesson text: section 5 gained a "**Gone out** is wider than **sold**"
  paragraph; "What You Will Do" step 6 and quiz l9-q5 say "went out".
- Open, Matt's point: spoilage or shrinkage would be `consumes`, not
  `provides`, so goods out does not catch it either. Inventory in
  general is (received + created) − (provided + consumed); a later
  lesson can subtract consumption the same way.

**Hidden-record hint rewritten.** When a report is right on Harbor Line
but wrong on Westbrook (`:hidden`), the old message named "Westbrook
Tees" (which reads as an instruction the student cannot follow) and
cited event ids they cannot see. Now: "That figure is right for Harbor
Line Shirts, but the report isn't yet…", the unseen event told as a
story from the record's new `:stories` map ("Suppose a company sends 20
blank shirts back to its supplier…"), and the lesson protocol question
the failing chip answers (`protocol-prompts`: Whose? / When? / Which
events? / Any condition?), never the chip itself. With Harbor Line's
new events this rarely fires; the oracle keeps it tested by grading
over Harbor Line minus the return and loan.

**Oracle:** `reporting-check` ALL AGREE (new checks for the return/loan
hints, goods out keeping the customer, goods received keeping the
supplier, and the hidden path).

**Matt's test account** has lessons 0-2 and 4-9 complete but not 3, so
the progress bar says "Intellectual Property", and an old level-5
drill is still open, which is what a reload lands on. To get into the
Reporting round from the browser console:
`assertive_app.state.set_current_level_BANG_(9); assertive_app.api.start_reporting_round_BANG_(9)`.
Resetting the account's progress is an open option he has not chosen.

### Where things stand (2026-11-10) — read this first

**Resuming (written 2026-11-10, the session closing cleanly).** The
tree is at `b98b6c5` plus the doc commit that carries this paragraph.
Nothing is half-built: step 4 (prepaid expense and depreciation as
reports) is finished, verified in the browser and by all four oracles,
and committed. The last commit was made from the Dropbox mirror because
the VPN was down, so **on choochoo run `git pull --ff-only` first**
(check `git status` there is clean before pulling; never `git checkout
-- src`). Then `./restart-backend.sh` if `.clj` files changed, and
confirm the watcher is still up (`http://choochoo.dyn.gsu.edu:8081/`).

The next block of work is step 5 of `SELECTION-AND-CALCULATION.org`,
and it lands the four decisions in `REPORTS-AND-ADJUSTING.org`
("Decided ... second session") in code:

1. **Records.** In `classification.clj`'s practice backstory
   (`backstory`, `record-variables`): a hire event that `allows` work
   at a rate; one work event per two-week pay period that `consumes`
   hours, `is-allowed-by` the hire and `requires` pay by its payday;
   paydays that `fulfills` the earlier promises, leaving the last
   period's promise open at 2026-12-31. A note (`Loan-001` or a new
   one) carrying its interest as a finite set of dated `requires`, some
   fulfilled, the last open at year end. The Harbor Line / Westbrook
   records in `reporting.clj` get the same shapes if Reporting is to
   show them; otherwise they stay with Level 5.
2. **Sources.** `je_derive.clj` builds `:sources` (prepaids +
   capital assets, from `open-prepaid` and `source-asset`) and
   `:working` for the pane. Add open pay promises and open interest
   promises (and, for bad debts, the open receivables with their
   `expects` probabilities) as pickable sources, each with its working:
   wages = the open period's hours x rate; interest = principal x rate
   x months/12 (`calc/time-share` already does the month count); bad
   debts = probability-weighted net of the open `expects`.
3. **Classifications.** `:accrue-wages`, `:accrue-interest`,
   `:bad-debt-expense` (templates at `classification.clj` ~3681-3715,
   patterns ~4415-4500): `reports` with `:source` and `:selects-kind`
   (`#{:pay-promise}`, `#{:interest-promise}`, `#{:receivable}`), drop
   the `requires` the accrual patterns still carry (`reports` stands
   alone), and give each a year-end template like `:record-depreciation`.
   `figure-requirement-met?` and the `:source-unmet` / `:figure-unmet`
   hints already generalize.
4. **Oracles and text.** Extend `test/assertive_app/reporting_check.clj`
   or the je-conformance check with the three new figures; rewrite the
   Level 5 accrual sections (wages, interest, bad debts) in
   `tutorials.cljs` as select-then-calculate, mirroring the depreciation
   section. Edit `tutorials.cljs` only when Matt's Emacs buffer is
   unmodified, then revert it.

Step 6 follows: `fulfills` patterns to Credit Transactions (Level 1),
the rest of the Level 5 text and quiz, Level 7, `:accrued`/`:earned`
promise kinds and `:pay-interest-on-note` re-homed. Open, not blocking:
no hidden-record separator yet for "the other party is a supplier" on
goods received; Wage Expense vs Wages Expense naming; the full-form
`collects/includes/excludes` adapter (step 7).

Testing notes for the browser are under "The selection interface's step
1 is built" below (tunnel origin `localhost:8081`, patch
`reagent.impl.batching.next_tick`, keep JS scripts under 45 s). Oracles
run locally with
`DATOMIC_DB_PASSWORD=dummy clojure -M:test -e "(require 'assertive-app.X) (assertive-app.X/report)"`
for `je-conformance`, `balance-conformance`, `served-check`,
`reporting-check`.

**Next work: rebuild Adjusting Entries as reports.** The design is
settled and written up in **`REPORTS-AND-ADJUSTING.org`**: read it
before touching Level 5. Later on 2026-10-09 Matt settled four
questions the code raised (what a work event derives; pay periods as
the work events; notes carrying their interest promises; `consumes`
drawn from the hire, as the SP example has it), moved `fulfills` up to
Credit Transactions, and dropped period-end reports from the capstone:
its "Decided ... second session" sections. The interface the rebuild
is built through -- selection by assertive criteria, including and
excluding, then a calculation; grading by extension with feedback
computed from what was collected -- is designed in
**`SELECTION-AND-CALCULATION.org`**, whose "Order of work" is the
plan. Step 1 of the list below is done, and so are steps 1 and 2 of
that note's order of work (next paragraphs), step 3 (hidden records)
after them, and step 4 for prepaid expense and depreciation. **Next:
the records for wages and interest (that note's step 5: hire, pay
periods, paydays; notes with interest promises) and the three
remaining adjustments through the same pick**, then `fulfills` to
Credit Transactions and the Level 5 text as a whole (step 6).

**Step 4, prepaid and depreciation as reports (2026-10-10).** The
`reports` assertion carries `:source`, the id of the event the report
selects; the pane offers the record's prepayments and capital assets
(`:sources` on the derivation) and, once a source and a basis are
chosen, shows what the record says (`:working`: the cost, the term or
life, the months in the period) without the figure -- the student does
the arithmetic. `calc/time-share` and `calc/life-share` compute the
share from the event (`months-through` counts whole months, the
report date being a month end); the press carries `:useful-life
{:years :salvage}` in the practice record and the prepayment starts in
a varying month. The classification's `:selects-kind` and
`figure-requirement-met?` make the source and the figure part of the
verdict, each with its own hint, and the derivation's check names the
share. Templates are year-end ("closes its books for 2026"). Level 5's
orientation example, protocol and the two sections are rewritten; the
accrual sections still carry the interim `requires` wording until the
records exist.

**Step 3, hidden records, is built (2026-10-09, night).** `records`
holds `:westbrook` (`:hidden true`): Westbrook Tees' 2026 with a
purchase return (`Return-001`, goods out to the supplier of their own
batch, which `readings.clj` now reads as `:supplier`) and a loan in the
year, beside the same shapes as Harbor Line. A report right on Harbor
Line is tried on every hidden record; if it collects differently there
the grade is "Not yet" with the hidden event described in words
("Return-001 (provides 20 blank tshirts; receives $80) is in your
report, and Cost of goods sold (accrual) leaves it out: the other
party, TextileDirect, is a supplier."). Hidden records are never served
or previewed (`visible-record`). The reading's "What You Will Do" says
a right report is tried on another company's record the student does
not see.

**Step 2, ending inventory, is built (2026-10-09, later still).** A
"on or before the report date" chip (`when`/`to-date`), a
`:goods-received-cost` reading (money provided or promised for goods
received), two more canonical reports (`:goods-received`,
`:goods-sold-to-date`) and `:ending-inventory` as their difference;
`gross-margins` became `differences`, each with its own messages. The
round has three more steps after the margins, and the Reporting reading
a section "A Balance: Ending Inventory" and a fifth quiz question. The
oracle checks 2,150 - 1,380 = 770 against `valued-on-hand`. Also that
evening: the lesson gate's "from previous lessons" follows the sequence
(`earlier-lessons`), not the level numbers -- Reporting had listed
`reports` and `fulfills` as already known, which Matt caught -- and a
lesson may add a `:words-note` to its orientation; Reporting's says
`reports` appears in its record for the first time.

**The selection interface's step 1 is built (2026-10-09, later).**
`reporting.clj` holds the vocabulary (`criteria`, `totals`); a
composition is `{:includes [chips] :excludes [chips] :calc {:total k}}`,
a chip `{:kind "flow" :value "goods-out"}`. `collect` runs the include
chips as one engine pattern and each exclude chip as its own predicate;
`grade` runs the student's selection and the right one over the record
and explains the difference event by event, naming the chip that
decides each, so an equivalent composition is right and a wrong one is
told which event it let in or left out and why. The composer
(`report-composer`, views.cljs) is chips with an add menu per clause;
the "but not" clause appears at the cash-basis step. A right report is
saved as a `recorded-report` (`:opts {:lesson "reporting" ...}`; the
Year-2 builder's replay skips those) and read back into the record
panel as "you", and the margins select from the reports in the record.
The capstone shares the composer and the grader, graded over its
correct books. *Known gap:* on Harbor Line's record, leaving "the other
party is a customer" off cost of goods sold still collects the right
events, so it passes; hidden records (that note's step 3) are what
catch it. *Testing:* the tunnel origin `localhost:8081` keeps its own
session, so sign in there as a test account rather than touching Matt's
session at `choochoo.dyn.gsu.edu:8081`. A Chrome tab the extension opens
is hidden, and Reagent renders on animation frames, which a hidden tab
never gets: set `reagent.impl.batching.next_tick = f => setTimeout(f, 16)`
in the page and it renders; `assertive_app.api.start_reporting_round_BANG_(9)`
opens the round for any signed-in account. Test accounts:
`reporting-1009@test.com` (fresh; holds two recorded reports),
`walk-0930@test.com` (course complete). In short (Matt, 2026-10-09): adjusting entries
are double-entry's idea, taught as 2101 teaches them; `reports` stands
alone — it selects events already in the record and calculates from
them, never with a `requires`; every reported figure is a selection and
a calculation, and the journal entry is double-entry's form of it;
adjusting entries "top up" what the period's events cannot give
directly. Order of work, from that note's checklists:

1. ~~Move Reporting (9) before Adjusting Entries (5) in
   `tutorials/lesson-sequence`~~ Done 2026-10-09: `[0 1 2 3 4 9 5 6 7 8]`,
   and Reporting's reading glosses the collection and the dividend in
   its record.
2. Reporting gains **ending inventory** (a balance-sheet figure; a new
   reading, cost of goods received; checked against the batch valuation
   in `test/assertive_app/balance_conformance.clj`).
3. Rebuild Adjusting Entries: each adjustment is a report selecting its
   source event (prepayment, equipment, hire, note) and calculating this
   period's share; first year from the originating event, later years a
   full year (= to date less earlier reports), the last year possibly
   partial. Wages hourly: work events `consumes` labor hours and create a
   payment `requires`, fulfilled on payday — expense is labor consumed,
   payable the unfulfilled promises (needs a lesson step on consuming
   labor). Bad debts: probability-weighted net A/R from `expects`.
   Earning an advance is a **delivery** (`provides` + `fulfills`), not a
   report. Start from Level 5's text as Matt last edited it; it still
   contains the 2026-10-09 interim wording (`reports` with no `requires`,
   "A note on the journal entries") that the rebuild replaces.
4. ~~The capstone gains period-end reports.~~ Dropped later that day:
   its year has nothing to adjust. Quarterly reporting stays out while
   piloting 2101. `fulfills` (collections, supplier payments, delivering
   on an advance) moves to Credit Transactions.

**Matt's walkthrough account is `resume-test@test.com`** (not walker2).
Lessons 0–4 complete; he was reading Level 5 (Adjusting Entries) when the
redesign began. To put him back at the start of a lesson, clear his
saved round — completed lessons stay. From `~/clojure/aalp` after
`. ~/.config/aalp/env`, run with `clojure -M`:

    (require '[assertive-app.schema :as schema] '[datomic.api :as d]
             '[assertive-app.progress :as p])
    (let [u (d/q '[:find ?u . :where [?u :user/email "resume-test@test.com"]]
                 (schema/db))]
      (p/save-drill-state! u nil))

**What changed 2026-10-07 → 09** (all committed; `git log` from
`bab32e3`): Production and Transformation split into Production (2,
plain printing) and **Intellectual Property** (3, new: bought designs,
design *varieties* as their own stock — `chain/item-id`,
`printed-tshirts/night-owl` — and production `is-allowed-by` printer and
design; `DESIGNS-AND-VARIETIES.org`); the made design held for
Intermediate (`:held-for`); rounds weighted per lesson (`drill-configs`
`:levels`/`:weights`); Legal and Regulatory reduced to `is-required-by`
(taxes, licenses; the rest held for Intermediate); a 2101 consistency
pass against the iCollege course (Alison Hollingsworth's Spring 2026
section): Income Tax Expense, Licenses Expense, Unearned Revenue,
**Merchandise Inventory** for goods bought to sell (chain/
`ready-goods-account`), **Sales Revenue** for goods sold, Equipment,
stockholders, gross profit, accruals/deferrals and the matching
principle in Level 5, specific identification named; Owner's Drawing
held (2101 is corporate) and the capstone's draw replaced by a declared
and paid dividend (T11, T12); `fulfills` names the promise
(`<event>/requires`); answers saved in full form (`:attempt/canonical`);
lesson markdown renders `` `code` `` and mixed bullet/arrow paragraphs.

**Hard-won rules:**
- **Edit `tutorials.cljs` through Matt's Emacs buffer state**: check
  `(buffer-modified-p (find-buffer-visiting
  "/sshx:choochoo:/home/mdeangelis/clojure/aalp/src/cljs/assertive_app/tutorials.cljs"))`
  is nil, edit on disk, then `(revert-buffer t t t)` via emacsclient.
  He edits that file as he walks through.
- **Renaming an account can duplicate a key** in `simulation.clj`'s chart
  of accounts (it happened twice: Unearned Revenue, Equipment) and the
  backend then fails to start ("Duplicate key"). Check `restart.log`
  ends "Server started" after every rename.
- **After a `.clj` change, run the three oracles** (`je-conformance`,
  `balance-conformance`, `served-check`) and, for anything touching
  costs or reports, compare the report figures before and after
  (reporting's `preview` and the capstone's figure over `correct-books`).


**Development now happens on choochoo directly (from 2026-10-06).**
Matt edits over TRAMP in `~/clojure/aalp` on choochoo, where the
shadow-cljs watcher rebuilds and hot-reloads the browser on save. The
Dropbox checkout is a mirror: pull into it, never push from it ahead of
choochoo. Rules for a session working there:

- **Never run `git checkout -- src` on choochoo.** Matt's saved but
  uncommitted edits live in that tree. On 2026-10-06 a checkout used to
  revert a test comment wiped an edit he had just saved; it was
  recovered from his Emacs buffer. Look at `git status` first, and leave
  his files alone.
- `.cljs` / `.css`: save, and the page updates in a second or two
  (watcher + hot-reload socket on 9630). `.clj`: the backend does not
  reload files and has no nREPL of its own, so run
  `./restart-backend.sh` (~45 s, detached: `setsid nohup ... &`). The
  nREPL on 7888 is the **shadow-cljs** JVM (`shadow.user`), not the
  backend: loading a `.clj` file there changes nothing the app serves.
- Commit on choochoo (author Matt when the edit is his), `git push
  origin master` works from there, then `git pull --ff-only` in Dropbox.
- From Matt's laptop the tunnel is `ssh -f -N choochoo-dev` (ssh config
  in system-configs, host mini-revere): 8081 app, 9630 hot reload, 7888
  shadow-cljs nREPL (ClojureScript, not the backend). On the VPN the app is also at choochoo.dyn.gsu.edu:8081 and hot
  reload works there without a tunnel.
- Test accounts from this work: `walk-0930@test.com` (course complete),
  `welcome-1006@test.com`, `welcome-1006b@test.com` (on the first gate).
  Login is email-only; an unknown address creates an account.

**Where the student-facing text lives**, for text edits as Matt walks
through: lesson pages, readings, quizzes and the welcome page in
`src/cljs/assertive_app/tutorials.cljs` (`level-tutorials`, `welcome`);
pattern descriptions and notes, and problem narratives, in
`classification.clj` (`classifications`, `transaction-templates`);
"Why these accounts?" explanations in `je_derive.clj` (`rulebook`
`:text`, `not-reflected-texts`); buttons and labels in `views.cljs`;
report feedback in `reporting.clj`; the capstone's year in
`capstone.clj`. Reading content is light markdown: `**bold**`,
`*italic*`, blank line between paragraphs.

**Matt is doing his own walkthrough** on a fresh account and editing
text as he goes. The 2026-10-06 session added, all live: the welcome
page (once per account, `:user/welcomed`), back navigation (lesson page
→ welcome / previous lesson; first section → lesson page; quiz →
reading), Common Stock throughout, interest revenue accrued on a
promise, fuller Level 5 notes, and `REVERSE-MODE-DESIGN.org`. Later that day:
Common Stock derives only when the business `provides` ownership units
(it had been the residual of any money in from a named party, so it
appeared on the first assertion of every cash sale; Matt: "Common stock
is still an exchange, just for ownership interest"), and the practice
round links back to the lesson's reading. Owner's Drawing is the mirror:
the business `provides` cash and `receives` back ownership units (it had
been the residual of money out to a named party). Matt is content with
ownership units for 2101 but wants owner's interest revisited for
assertive accounting itself -- see DESIGN.md, "Owner's interest beyond
2101".

**The walkthrough is done (2026-09-30).** Matt and Claude went through
every lesson in the pilot's order as a student — 0, 1, 2, 4, 5, 9, 6, 7,
8 — each tutorial, quiz, practice round, check-in and look-back, then
the capstone's own year to "Course complete" (account
`walk-0930@test.com`, which reached "All lessons complete"). Thirty-odd
commits came out of it, `31ba4db..d45fc6c`; `git log` reads as the list.
The ones that changed how the app behaves, not just what it says:

- **Silent failures are said out loud.** A failed request puts a bar at
  the top ("Something went wrong talking to the server, and the screen
  may be behind") instead of leaving the entry stale. It caught two
  server faults during the walkthrough that had been invisible: the
  derive route's telemetry choking on a two-input production, and the
  capstone's cash-revenue report adding quantities stored as text.
- **Kinds unlock by lesson**, from one table (`unit-kind-level`):
  intellectual property and labour at Level 2, ownership units at 6.
  The production words are hidden until their lesson (`held-codes`).
- **Panes appear in the order the student adds them**; the batch step
  is a real radio group under the sentence, and the verdict sits above
  the entry.
- **An accrual names who is owed** (`requires` with a party: employees,
  the lender) and that names the accounts — Wages Payable, Interest
  Payable. The tutorials say so.
- **The Reports pane carries the amount**, and offers Distribution /
  Declared so a dividend can be declared. The party list offers a
  template's literal party ("Shareholders").
- Due dates are computed from the problem, in days or months. A design
  made in-house can be answered (labour, the designer, an IP creation).
- Every served pattern has a note; SP is no longer in server text.

**Next:** decide the open questions below, then the pilot itself.

### Decided after the walkthrough (2026-10-05)

- **Common Stock is the only equity-in account.** Owner's Capital is
  gone from the rulebook, the templates, the tutorials and the Guided
  Year's text. 2101 uses the corporation's word, and at this stage a
  proprietor's interest is the same position; no assertion is asked to
  tell them apart.
- **Interest revenue accrues on a promise, like interest expense.**
  `reports revenue (accrual)` + `requires: the borrower is to provide`
  derives Interest Receivable / Interest Revenue; with no party named it
  reads Accrued Receivable / Accrued Revenue, as the expense side reads
  Accrued Expense / Accrued Liabilities. The promise has its own kind
  (`:earned`) so a collection can keep it; and keeping any accrued
  promise now clears the account its party named (Wages Payable,
  Interest Payable, Interest Receivable), which closed a conformance
  conflict on the interest payment. The party list offers "the
  borrower".
- Level 5's pattern notes read the assertions into the accounts, in the
  Level 4 style.

Still open: SP remains the tutorials' worked example; practice belongs
to other companies. Kept deliberately for now.

Noted for after the pilot (2026-10-06), both as org files in the repo:
- `WELCOME-PAGE.org` — a page shown once before the first lesson's
  gate, saying what accounting by assertion is. **Wired in 2026-10-06**:
  `:user/welcomed` on the user, `POST /api/welcome` on Begin, the flag
  in the login and progress responses; reopenable from the header's
  "About this course", where the button reads Back. Text lives in
  `tutorials/welcome`.
- `REVERSE-MODE-DESIGN.org` — the student writes the entry, the system
  maps it to the assertion pattern and asks them to fill the gaps the
  entry cannot say (what the equipment allows, whom the promise is to).

### Where the work turned (2026-09-28 → 09-30)

The pilot runs **the lessons, not the Guided Year**. The Guided Year's
script was eight days of Level 0–1 purchases with no sale and no period
close; students need more scaffolding than running a business allows;
and the lessons for every level were built but unreachable. The Guided
Year's code is kept, hidden (`AALP_FLOW`, below).

**The student's path:** lessons 0, 1, 2, 4, 5, **9 (Reporting)**, 6, 7,
8 — `tutorials/lesson-sequence`; the numbers are keys, not positions,
and no number is shown. Each lesson: orientation page → tutorial and
quiz → practice round (8 of 10, or 5 in a row) → **check-in** (the
round's result, new words, what the lesson records, its minimal pair,
then three look-back problems from earlier lessons: informs, never
relocks). Reporting's round is four report tasks over a fixed company
year. The Capstone's round is followed by **the student's own year**:
record Campus Threads' 2026, review and correct it, report on it.

### What was built, in one list

Content
- Level 3 folded into Level 0 (sales, revenue from the pattern, cost of
  goods sold, naming the batch). `reports` introduced at Level 5.
- Opening pages written for Legal (4) and Capstone (8); Level 8's
  framework table rewritten; level numbers out of all student prose.
- `fulfills` taught at Level 5 — earning an advance, and now **collecting
  a receivable and paying a supplier** (both practised there).
- Design creation expensed (Wage Expense; the design recorded, not
  carried), taught beside buying a design at Level 2.
- Labour costed into product moved to **2102**; its four templates are
  held, marked. `supplies-used` held (duplicates `production-direct`).

The model and grading
- A purchase states its own purpose (`expects`/`allows`); history no
  longer places received goods. When the record holds the same pattern,
  the assertion is **prefilled as a changeable default** with a note.
- `expects` optional on the business's own obligations; required on
  claims owed to it, with a **fading prompt** ("bound to pay is not will
  pay") until the student has shown it (progress `:demonstrated`).
- `fulfills` **names an open promise** in the record, and keeping it
  clears that promise's account. Dividends as ACCT 2101 teaches them
  (DR Dividends, a temporary account). Owner's withdrawal → Owner's
  Drawing. Grading checks the promise is open and of the right kind.
- Feedback shows the correct entry once, priced; the student's once.
  An entry's debit and credit stay together. The live entry no longer
  prices lines from the problem's answer.
- Two classifications added: `receivable-collection`, `payable-payment`.

Reporting (see LESSON-REPORTING-DESIGN.org)
- assertive-engine `20fccd4`: readings on events, patterns and totals
  over them, several flows per event, `fulfills` targets, reports over
  reports. AALP supplies the readings (`readings.clj`).
- `reporting.clj`: Harbor Line's fixed 2026; compositions in five parts
  graded part by part; accrual and **tax cash** gross margin (Reg.
  1.471-1(b)(4): inventory cost deductible the later of paid and sold).
- `capstone.clj`: Campus Threads' year recorded by the student, judged
  entry by entry, reported on over their own books with the difference
  from correct books traced to the entries behind it.

### Running it

- choochoo (`ssh choochoo`, needs the GSU VPN): backend
  `./restart-backend.sh` (reads `~/.config/aalp/env`), shadow-cljs watch
  already running detached (8081 dev server, 9630, nREPL 7888 -- shadow-cljss, not the backends).
- **`AALP_FLOW=lessons`** is set in `~/.config/aalp/env`; delete the line
  and restart the backend to get the Guided Year back.
- From a laptop: `ssh -f -N choochoo-dev`, then http://localhost:8081;
  the tunnel carries 8081, 9630 (hot reload) and 7888 (nREPL).
- Workflow **until 2026-10-06**: edit the Dropbox checkout, scp to
  choochoo, commit locally, push, fast-forward choochoo. **Now**: work
  on choochoo directly and pull into Dropbox -- see "Start here".

### Checks (all green at `cba2e50`)

    P='{:paths ["src/clj" "src/cljs" "resources" "test"]}'
    clojure -Sdeps "$P" -M -e "(require 'assertive-app.je-conformance) (assertive-app.je-conformance/report)"
    clojure -Sdeps "$P" -M -e "(require 'assertive-app.balance-conformance) (assertive-app.balance-conformance/report)"
    clojure -Sdeps "$P" -M -e "(require 'assertive-app.served-check) (assertive-app.served-check/report)"
    # assertive-engine:  clojure -M:dev:test

Conformance 40 match / 1 partial / 8 gap / 0 conflict (the gaps are
labour and Level 4 intangibles); both balance records agree; served
problems 37, 0 issues; engine 56 tests, 0 failures.

### The walkthrough's checklist (all seen 2026-09-30)

- [x] Login lands in the lessons; the progress bar; finished lessons
      reopen for review.
- [x] Level 0: the new selling section; a cash sale and its batch step.
- [x] Purpose prefill on a second purchase of the same item.
- [x] The claim prompt on a credit sale, and that it fades.
- [x] Level 5: earning an advance, a collection, a supplier payment —
      the promise list, and what the entry says if `fulfills` is left out.
- [x] Level 6–7: declaring and paying a dividend; repaying a note.
- [x] A check-in with its look-back round.
- [x] Reporting: the four tasks, a deliberately wrong part, both margins.
- [x] The capstone: record the year with a mistake or two, review,
      revise, report — and "Course complete".
- [x] Wording and layout throughout: anything that reads oddly.

### Open, not blocking

- 19 `@test.com` accounts from earlier sessions remain (the one this
  session made was removed). Check which the study tooling uses before
  removing any.
- Optional: a second fixed company for Reporting (a printer, so
  production costs reach cost of goods sold).
- Year 2 still says "Report Builder unlocks at Level 3"; Year 2 is hidden
  in the pilot, so this waits.
- The engine's `accrual-revenue-spec` / `cash-revenue-spec` are the
  paper's first pass (documented as such); AALP does not use them.

### Notes for driving the browser from Claude

- A tab in the background does not redraw (Reagent waits on animation
  frames): call `reagent.core.flush()` before reading the page, and
  expect screenshots of a hidden tab to time out.
- Keep JavaScript results short and free of `=`, `?`, `&` — longer page
  text was withheld by the tool's filter.
- In a hidden tab `setTimeout` is throttled and the tool gives up at
  45 s: keep each call to two round-trips or fewer, and drive through
  state rather than the DOM — `assertive_app.state.toggle_assertion_BANG_`,
  `update_assertion_parameter_BANG_`, `assertive_app.api.derive_je_BANG_`,
  `submit_answer_BANG_`, `capstone_record_BANG_`; read the grade from
  `state.feedback()` and the entry from `state.derived_je()`.
- The browser caches `cljs-runtime` modules across shadow rebuilds:
  `fetch(url, {cache: 'reload'})` then `location.reload()`.
- Item ids are hyphenated as the menu writes them (`t-shirt-printer`);
  a hand-typed `tshirt-printer` is a wrong answer, not a bug.

## 2026-09-20

**The orientation page, and the requires/expects model
reaching the places that had not heard about it.**

### The gate has a front page now

`tutorial-gate` used to show a title, a subtitle, one line of
boilerplate and two buttons — one of them "Think you already know this?
Skip to the practice round." Students were being asked a real question
on a screen that told them nothing. The orientation IS that screen
(`CLOSING-ENTRY-STUDY.md` §4): no step added to the flow, a hollow one
filled, both exits unchanged.

Six slots. Two matter more than the rest:

- **The vocabulary is computed**, from `/api/assertions`' new
  `:vocabulary` field — every assertion's code, label and level,
  unfiltered. It cannot drift from what the sentence builder allows.
  The filtered `:assertions` is untouched and still drives the builder,
  because that set is what the student may *say*.
- **The minimal pair** is the centrepiece: two sentences differing in
  one word, landing in two accounts. Authored for 0, 1, 2, 5, 6, 7.
  Levels 3, 4 and 8 fall back to the vocabulary slot alone — thinner,
  not broken.

Levels 5, 6 and 7 add **no assertions at all** and sixteen
classifications between them. That is the hardest thing in the app to
see, and "No new words at this level" is the page's headline there, not
a gap.

### The lending model, and two rules that were owed

Level 7 taught that `expects` creates Notes Receivable. Its own
classification has required **both** `requires` and `expects` for a
while, so the tutorial was teaching an answer the drill rejects — the
same shape as the confidence-slider fault. Level 8's capstone table was
already right; Level 7 was the outlier.

Correcting the words exposed that the rulebook could not honour them:
`:notes-receivable-creation` derived Cash and not Notes Receivable, and
`:interest-revenue-accrual` derived nothing at all. Both now have
rules. **`requires` makes the asset, everywhere** — a borrower is bound
exactly as a credit customer is.

Level 5 also claimed to introduce `reports`. It arrives at Level 3.

### Known and not fixed

- **Nine JE-conformance gaps remain** (`production`, `design-creation`,
  `dividend-declaration`, the L4 legal set, …) and five partials. Run
  both oracles from `test/` with
  `clojure -Sdeps '{:paths ["src/clj" "src/cljs" "resources" "test"]}'`.
- **A drill round can trap a student who is failing.** `owed` prefers
  patterns you missed and have not since got right, excluding the one
  just served — so with exactly two owed and nothing correct, it must
  alternate between them until one lands. Working as designed. What is
  arguable is that `unreachable?` stays false while a streak is
  *arithmetically* reachable, so a student at 0-for-5 is not offered
  the tutorial until 0-for-10.


## 2026-09-18/19

**Four changes, each of which made the next one possible. Read them in
order; the last two only make sense after the first two.**

### 1. The business is a reading, not a stored total

Cash, inventory, equipment and what is owed each way were running
totals that `apply-effects` updated from the previous total and nothing
ever recomputed — the exact error `chain.clj` spends its docstring
condemning, sitting in the middle of the simulation. `business-report`
(simulation.clj) reads them off the chain now, **at a date**, which is
the point: a stored balance cannot answer "what was cash on 15 March"
and a reading answers it the same way it answers today.

Period, moves and date stay stored. **The business is a reading; the
game is a state.** The seven derived attributes are gone from the
schema and retracted from old entities (`retract-derived-state!`, 36
datoms on choochoo).

Starting cash had to come from somewhere, so **the funding is an event
now**: `ensure-funded!` writes it on first sight of a simulation, and a
student's ledger opens with "The owner puts $10,000 into the business
to start it."

### 2. balance_conformance.clj — the second opinion

Two independent paths from one record to the same business: post every
event's derived entry and total the accounts, or read the chain. The
rulebook and the readers were written separately, so agreement is
evidence. **Run it alongside je_conformance from now on** — the
readings ARE the simulation's balances, so a derivation change now
moves them.

It found two things on its first run. A borrowing derived its Cash
debit and no credit at all (a practice record was out by exactly the
loan principal, every time) — one rule, `:notes-payable`, and both
records balance to zero. And a reseller's Finished Goods came out at
minus forty, which was not a fault: its first purchase posted to "not
yet classified" because nothing had yet said what blank shirts were
FOR. Which led directly to:

### 3. A purchase says what the goods are for

`expects` moved to **Level 0** and the four inventory purchases require
it. A student buying shirts says whether they will be printed on or
sold on as they stand, and that is the only thing separating raw
materials from merchandise — same shirts, same money, same vendor.

    expects consumes blank-tshirts, creates printed-tshirts -> raw materials
    expects provides blank-tshirts                          -> merchandise

New role `:sellable` in chain.clj. The drill hands a shop-with-no-press
about half the inventory purchases, so two students get the same
transaction and correctly answer it differently.

**Matt's reading of why this works, which is now in the Level 1
tutorial:** a probability on your own PROMISE is idle, because you
decide whether you pay a bill you agreed to pay. A probability on your
own PLAN is not, because the press may break and the order may be
cancelled. Level 1 then points the same assertion at somebody else's
action, where the number drops below 100% for reasons a manager would
recognise.

Both scripted modes needed catching up and I deployed before checking
them: six of the guided year's eight days printed a literal "{purpose}"
and resolved `:confidence` to the unresolved keyword. Fixed. The
simulation had the same hole plus two older ones — it substituted
template variables with a bare string replace that knew no default for
`{company}` and no date formatting.

### 4. The entry moves as you assert

Derivation is continuous everywhere, driven by a watch on
`:selected-assertions` (api.cljs) rather than hooks on controls — so
parameter edits count too. **"What would this produce?" and "Explore"
are gone**, because they were the same idea asked for twice and a
toggle nobody finds is a feature that mostly does not happen.

Before submission the panel says **"What your assertions produce so
far"**. That matters: an entry can report balanced while a line carries
no amount, so a balanced-looking panel must not read as a verdict.

It leaks nothing — the derivation never consults the correct
classification. A student who already knows the entry can work
backwards to the assertions producing it, which is Matt's call and
deliberate: that student has learned the course and is now learning the
assertions.

### And therefore: telemetry

Continuous derivation means `/api/derive-je` receives the construction
of every answer for free. `telemetry.clj` records it, plus three
signals the server cannot see (a journal-entry line opened, a section
left and in which direction with its dwell time, the chain opened).

`(telemetry/report)` — same shape as the conformance oracles — answers
three questions: which patterns are hard to BUILD as distinct from hard
to get right; which sections hold students and which they return to;
and whether anyone opens a rule at all. `construction-shape` is the
per-problem version, and `:removals` is its sharpest number: forward
reasoning accumulates, backward reasoning searches.

Two rules in that namespace are load-bearing. Writes never fail a
request. And nothing is collected that is not about learning.

**Status, 2026-09-19 (Matt):** this is for testing the software and the
approach, not evaluating students. The IRB conversation belongs with
the publication plan and has not happened yet. Also note the baseline
moved this week — live derivation is a different instrument, so any
comparison against c7–c10 is against a different platform.

### Worth knowing

- **Prices are pinned to `physical-items`** — sales at sell-price,
  purchases at unit-cost, blanks gained `:sell-price` 9. A blank shirt
  used to sell for $25, the price of a printed one.
- **The tutorials now say the pattern is the lesson.** Level 0 shows
  the swap (same four assertions, shirts on the other side, every
  account changes); Level 1 says `requires` stands IN PLACE OF money
  that did not move, or BESIDE money that did — one assertion, four
  accounts. Matt's framing, and sharper than anything that was there.
- Conformance is **32 match, 0 conflicts, 10 gaps**; both fixture
  records agree and balance; 960 generated problems clean.

> **RESOLVED 2026-09-18 — the engine no longer stores anything.**
>
> The fault filed in `ENGINE-STORE-DIVERGENCE.md` was real: with the
> password set, a failure to open `aalp-engine` dropped the engine to
> memory while the main database kept persisting, and student-recorded
> reports lived in the engine *only*. It never fired on the evidence
> that survived, and it is now gone rather than guarded.
>
> **AALP's Datomic database is the single store of record.** The engine
> is built from a student's events per request and thrown away with it
> — nothing in an engine store is a fact that would be missed if the
> store vanished. `aalp-engine` is no longer opened; `engine-db-uri` is
> a stub kept so nothing breaks on read.
>
> **A report is an event**, and lives with the others.
> `:recorded-report/*` keeps a composition's spec AND its figure: the
> spec alone would answer differently as the record grew, and the
> figure alone could not be argued with. Replay reconstructs a recorded
> report exactly as recorded rather than re-running its query, so
> comparing what was reported against what the record now says stays a
> question someone can ask rather than one silently answered.
>
> Read `ENGINE-STORE-DIVERGENCE.md` for the history — how an index
> added *alongside* the record in April became load-bearing in July
> without the storage architecture being revisited. It is the best
> account we have of how this kind of drift happens.
>
> **Done since:** `:business-state` was the same category error one
> level down, and it is change 1 at the top of this file — seven
> derived attributes retracted, the rest read from the chain. Nothing
> from that session is still open.
>
> **For everything else from that session, read
> `SESSION-2026-09-PICKUP.md`** — decisions already taken, and the
> cheap work items (`:level` on episodes; `energy-unit` in
> `unit-type-options`).

**2026-09-17. A walkthrough as a student, and what it broke loose.**

Read the level-numbering note below this one first if anything mentions
a level above 3. Then:

### The grading fault worth knowing about

**The confidence slider read 85% before it had been touched, and the
selection held no confidence at all.** Every credit sale and every
prepaid was gradeable wrong this way, and had been since the slider was
written: the classification failed its `:expects {:confidence :any}`
check and told the student "Confidence needs a value" while the screen
showed one. Fixed — the handle sits at the middle and says "not set",
and a click writes the value even when it does not move.

Two things followed from the same answer. A blank parameter scored 1.5
against a missing assertion's 1.0, so an answer with every assertion
right and one box empty was scored further from the right pattern than
from one the student had never invoked; `:parameter-blank` is 0.75 now.
And the feedback showed "your entry" and "the correct entry" as the
same four lines whenever two classifications call for the same
accounts — it says what is actually wrong instead.

**The bad-debt entry had never had an amount.** The confidence panel
computed a total and stopped; nothing put it on the `reports`
assertion, so every bad debt derived unpriced, in every mode, since the
panel was written.

### What `expects` and `requires` each do (settled 2026-09-17)

Checked against ACCT 2101 directly (Topics 1 and 6, slides and speaker
notes — downloaded from iCollege).

- **"Probable" appears zero times in the course.** Topic 1 teaches the
  post-2021 CON 8 definition verbatim: "Assets = a present right of an
  entity to an economic benefit." There is no probability threshold in
  the course, and FASB removed the word from the asset definition in
  2021 precisely because it was read as one. **Do not build a
  recognition gate on confidence.** This was considered and rejected.
- **`requires` creates assets, and governs revenue too.** On a credit
  sale the promise makes the goods going out a sale, fixes the amount,
  and puts the claim on the books. `monetary-source` names the
  assertion an amount was taken from, so the revenue line says
  `requires` rather than leaving $625 with no visible source.
- **`expects` posts no line anywhere.** It reaches the books in one
  place: at period end the allowance is estimated from the confidences
  and the charge is Bad Debt Expense, matched against the sales that
  produced the debts. Revenue is never reduced.

### Three bad-debt methods, all reading the record

2101 teaches percent of sales, percent of receivables and aging, all
from historical rates. The platform had only the confidence-driven one
— the better estimate, and the one nobody sits an exam on. All three
are offered now and all three grade correct.

- `chain/aging` is `promises` bucketed by how far past due at a date.
- `chain/credit-sales` is a different question: what was SOLD on credit
  in the period, settled or not. Do not merge the two.
- Both ride back with the derivation (`:aged-receivables`,
  `:credit-sales`), so no new endpoint and no second round trip.
- The aged panel says the thing students get backwards: the schedule
  gives the ALLOWANCE, the expense is that less what is already there.

**The arithmetic lives in `assertive-app.calc`**, used by the
calculation builder AND by the derivation, because the derivation now
checks the student's figure against the method they named. The
`reports` assertion carries the inputs that produced its figure — a
calculation recorded with its provenance, which is the research model's
own argument. Arithmetic only, never judgment: the rate against an age
class is the student's and is not second-guessed.

### Smaller things, all deployed

- Sixteen narratives named the assertion they were testing ("provides
  25 blank t-shirts" → `provides`). They say it in English now.
- The counterparty was auto-filled, which defeated the dropdown added
  the day before and picked the first of vendor/customer/employee
  regardless of the transaction. Removed; the date is still filled in.
- Prices are pinned to `physical-items`: sales at the item's
  sell-price, purchases at its unit-cost, blanks gained a `:sell-price`
  of $9. A blank shirt used to sell for $25 — the price of a printed
  one — in a shop whose record showed it buying at $5.
- Costing is the second act again: the inline batch picker on
  `provides` is walkthrough-only, where episode 5 asks for it by name.
- Explore mode was wired to the old assertion-button panel, so in the
  sentence builder it explained lines and never changed them.
- The due-date picker opened on today and its max was 2026-12-31, so a
  twelve-month prepayment made in August had no expressible due date.

### Open, in rough order

1. `accrued-wages` and `accrued-interest-expense` have identical
   required assertion sets — the record cannot tell wages owed from
   interest owed. A modelling decision, not a bug.
2. Pricing labour blocks `copyright-design` and `trademark-brand`
   (`:derivation-pending true`, not served) and the L2 queue items
   `production-with-labor` and `design-creation`. The honest fix is a
   wage in the record, from a hire the practice companies do not make.
3. `pay-dividend` narrates a declaration in the future.
4. Test accounts on choochoo from two sessions of walkthroughs.

Deliberately NOT doing: showing two bad-debt methods side by side.
Matt's call, 2026-09-17 — it is for the student to explore, and it
would distract from the app's purpose.

**2026-09-16. The level numbers moved. Read this before anything that
mentions a level above 3.**

Three ladders numbered the levels and disagreed from 3 up. The tutorials
taught Adjusting Entries at 4; the templates and the simulation both put
adjusting entries at 5 and a legal/regulatory family at 4. The drill
fetches problems at the tutorial's level, so a student who read about
depreciation was served UCC sales and LLC formation — a family with no
tutorial anywhere — and nothing above it was reachable at the level that
taught it. Decided with Matt: write the missing tutorial rather than
renumber the templates.

| level | is now |
|---|---|
| 0 | Cash Transactions |
| 1 | Credit Transactions |
| 2 | Production and Transformation |
| 3 | Cash Sales |
| **4** | **Legal and Regulatory Context (new)** |
| 5 | Adjusting Entries (was 4) |
| 6 | Equity Transactions (was 5) |
| 7 | Notes and Interest (was 6) |
| 8 | Capstone Review (was 7) |

Tutorial N now equals template-family N everywhere. Quiz ids moved with
their levels (`:l4-q*` are the new legal ones). `accounts-by-level`
gained an 8. The level selector and the progress panel are generated
from `tutorials/all-levels` instead of hand-kept literals that stopped
at 4.

**Level 4 was not answerable before it was taught.** `is-required-by`
and `is-protected-by` were parameterized with no `:sentence`, so
selecting one did nothing visible; `is-allowed-by` could only point at
equipment though every legal template asks it to name a statute. All
three now render, and `is-allowed-by` takes either — which is the
level's first teaching point.

Four of its templates were broken in ways nobody had seen because nobody
had been served them: `ucc-sale` named neither goods nor price,
`hire-employee` narrated an agreement and asserted money had moved,
`contract-sale` said payment was due in 60 days *and* asserted
`receives monetary`. All three are fixed. `copyright-design` and
`trademark-brand` give hours but no rate, so nothing says what the
design cost; they carry `:derivation-pending true` and are not served.
`generate-problem` skips any template with that flag.

### Adjusting entries read the record they adjust (2026-09-16)

`chain/promises` returns what the record still owes and is owed, one per
`requires`, sorted by what moved in the same event into `:receivable`
`:payable` `:prepaid` `:advance` `:borrowing` `:lending`. Any `expects`
in the event travels with the promise, so the allowance for doubtful
accounts is that query and nothing more. `chain/capital-assets` returns
what the record says is held to be used rather than sold.

A template declares what it reads (`:reads-record [:prepaid]`) and
`practice-backstory` carries those promises and no others — a Level 0
record stays short; an adjusting entry has something to adjust. The
fitting lives in `classification/record-variables`.

Accrued wages is the only adjusting entry that legitimately stands
alone. Accrued interest moved to 7 with the notes and reads a loan the
company took.

**2026-09-09.** A walkthrough of the platform as a new user, and what it
changed. The headline: **cost of goods sold is now the student's own
act.** Everything below about cohorts c7-c9 still stands and is still
the reason the instrument is what it is; read this section first, then
the instrument note, then the round summaries.

### Cost matching is a second act (2026-09-09)

Recognizing revenue does not cost the goods. It raises the question, and
only the record can answer it.

- **The cost lines do not price themselves.** `resolve-amount`'s
  `:cost-basis` branch leaves cost of goods sold and its inventory
  credit unresolved until the student names the lot the goods came out
  of. It refuses a lot that cannot bear the sale: wrong item, too few
  units, no such batch. Each refusal is the record's own sentence, shown
  on the face of the entry rather than in a tooltip. Pricing silently by
  weighted average performed the matching on the student's behalf and
  taught that it was not a decision.
- **In the drill**, a costing step appears once the sale assertions are
  correct, lists every lot the practice company holds, and holds the
  advance until one is named. The student asserts nothing there; they
  identify the lot.
- **In the Guided Year**, the sale commits as it always did — a sale can
  be booked without its cost, which is what a periodic system does — and
  the unmatched cost is carried as an obligation. `guided/day-payload`
  will not serve the next day while `guided/unmatched-costs` returns
  anything; the student gets a costing view instead, and clears it via
  `POST /api/guided/cost`. Enforcement at the close, not at the
  keystroke, which is where real systems put it.
- **The obligation is derived, never stored.** `unmatched-costs` scans
  the ledger and re-derives; there is no flag to set or to get out of
  sync. Same principle as positions and costs.
- **Practice backstories carry two lots** of the sale item at different
  costs, so the pick changes the money: resellers a smaller later
  purchase, printers a smaller run spreading the same two cartridges
  over fewer shirts. Of 131 sampled sales, 128 offer two lots at
  differing costs and 78 include one too small to bear the sale.
- **Sale quantities clamp to the largest single lot**, not to total
  on-hand. Two lots of 20 and 15 hold 35 between them and cannot cost a
  sale of 25 out of either — which would have made the step unsolvable.
- **The sale narratives no longer quote the unit cost.** The record is
  the only place it can be found.
- **Backstory outflows name their batches** (`Sale-001` its purchase,
  each printing run its shirts and ink). An outflow that names no batch
  draws none down, so the picker used to offer shirts the company had
  already sold. Batch `:left` now agrees with `on-hand` across every
  sampled problem. The rule itself is unchanged and deliberate
  (`chain.clj:242`): only a named outflow depletes a lot.

Not built: the **simulation** (Year 2) still commits a sale server-side
the moment the classification is correct, before any costing step is
reachable, so its ledger can hold an unpriced cost line. The Guided Year
pattern — commit, carry the obligation, enforce at the close — is what
it wants.

### Driven in the browser, and what that found (2026-09-09)

A Year 1 sale was played end to end on choochoo as
`costing-test@test.com`. Three things only a live run would have shown:

- **Year 1 has no sale.** The script is eight days of purchases and
  gates (`guided.clj`), so the costing gate cannot fire there at all.
  Everything below was therefore exercised in Year 2. If the Guided Year
  should teach the matching, it needs a sale day — and cohort notes
  already say learners reached the post-test never having met one.
- **No ledger event carried `:has-identifier`.** `chain/batches` skips
  any event without one, so a student's own books held *no lots at all*:
  specific identification was impossible on their own record, the lot
  dropdown was always empty in both ledger modes, and the costing gate
  could never fire. Practice worked only because `practice-backstory`
  names every event. `save-ledger-entry!` now assigns a readable id
  (`Buy-002`, `Make-004`, `Sell-011`) covering both modes.
- **A lot exactly consumed by its own sale deadlocked.** Naming it drew
  it to zero, it fell out of the `pos? :left` filter, and the sale that
  emptied it became permanently unpriceable. Emptied lots now stay
  visible to validation, and a lot's capacity is `:left` plus whatever
  this event itself drew from it.

Verified live: the panel lists every lot; picking ink is refused with
"Buy-003 holds ink cartridges, which is not what was sold"; picking
Make-005 prices the entry at 10 x $4.92 = $49.21 (Make-004 would have
given $75.00); the obligation clears and actions start again.

Note on which path rendered: in Year 2 `guided/day-payload` intercepts
with the costing payload before its year2 branch, so the shared panel
renders through the guided route. The simulation's own server-side
enforcement (`/api/simulation/state` reporting `:costing`,
`start-action` and `advance-period` refusing) was verified by API.

### Faults found and fixed in the same pass (2026-09-09)

- `is-incorrect?` in the feedback panel compared a JSON string to a
  keyword and was **permanently false**. The "(incorrect)" heading, the
  incorrect-entry styling, and the entire "The correct entry should be"
  comparison had never rendered, for anyone. Now they do — worth
  looking at deliberately, since nobody has seen that comparison.
- Journal-entry line annotations came from a one-assertion-one-account
  map that resolved nothing for cost lines, then stamped the
  counterparty onto every line. They now come from the derivation's
  provenance, so a cost line reads `provides + has-counterparty`.
- Derived lines sort debits before credits within each entry, grouped by
  `:entry-label` so a sale's revenue and cost entries stay paired.
  Rulebook order had put the credit first on every cash purchase.
- Tutorial sections scroll to the top when paged.
- Narrative blank lines render as real paragraphs; the global
  `* { margin: 0 }` reset had collapsed them to a space.
- The chain is its own collapsible panel, not part of the narrative
  block.
- Student-facing strings use em dashes, not double hyphens.
- `apply-template` capitalizes the opening letter, so a template may
  begin with a variable ("the landlord's electrician came out…").

Deployed to choochoo and committed (`fcf3bde` and the commit after it);
local, choochoo and origin were in sync at the end of the session.

**2026-09-07, evening.** Three cohorts ran today (c7 -> c8 -> c9), two
rounds of platform changes are deployed, and c9 turned up a fault in the
**measuring instrument** that colours every post-test since c7. Read
that first, then the round summaries.

### The instrument: the walkthrough was gone before the post-test

Every learner in c7, c8 and c9 is a `claude -p --resume` session of ~180
turns of screens. Each one **compacted once, during the first drill**:
Claude Code replaced the walkthrough turns with a model-written summary
(the c9 novice's summary even says equipment "doesn't get allows",
which is wrong). At the post-test the learner answered from that
summary. So a learner who at turn 8 wrote "Owner's Capital ... the
account name is determined by what didn't go out", answered the quick
check right first time, and at turn 11 wrote "a journal entry is one
event measured in money from two sides ... that's why it balances",
wrote at the post-test "I never saw a funding transaction's journal
entry displayed on a screen" -- and scored 0. c8's traditional learner
"never saw a cash sale" the same way.

Consequences: the episode-1 items (de1, de5, aa2) and anything taught
once early were **systematically under-scored** in c7-c9; late and
drilled material (aa4-aa7, aa10, the sale) was not. The c7 reading
"told reasons don't land for the novice" is partly this artifact. The
round-one and round-two changes are still good pedagogy (the active
step and the check both produced clean clicks in the transcripts), but
the post-test numbers behind them are not the evidence they seemed.

Fixed in the learner-lab skill (system-configs, `learnerlab/`):
`Session.compactions()` counts compactions from the session file and the
report's Firewall line now says "session compacted n time(s)"; and the
learner is handed its **own think-aloud notes** back before the exam
(`--no-notes` turns it off), so the post-test is open-notes -- the
honest version of a student re-reading their notebook. c7-c9 summaries
were back-filled (all 1 compaction; regenerated reports say so).

**Cohort c10 ran on the fixed instrument** (`study/runs/report-c10.md`),
and the first version of the fix was itself wrong: handing 38KB of notes
to the compacted learning session compacted it again (s102), and the
learners quoted their notes as if they were screens, which the verifier
rejected -- the whole cohort scored near zero for want of *evidence*,
while the answers were right (the novice's inherited-classification
answer was word-perfect). Second version, now in the skill: the exam is
a **fresh session** of the same persona seeded with its notes; a quote
found only in the notes verifies with source "notes" (the notes were
written at the screen and gatekept as written); the grader is told
which; the report's evidence column says how many came from notes.
c10 regraded from its saved answers under that verifier:

    de: 0.6 -> 1.87    aa post 1.9
    aa2 why Owner's Capital  2 / 2 / 2   (c9: 0 / 2 / 2;  c7-c8: 1s)
    de5 why it balances       2 / 2 / 2   (c9: 1 / 2 / 1)
    aa4 inherited class.      2 / 2 / 2
    aa6 cost flow             2 / 2 / 2   (c9: 1 / 1 / 1)
    de1 debit/credit          2 / 1 / 1
    aa10 asset vs expense     2 / 0 / 2   (s102 offered no evidence at all)

So on an instrument that lets the learner consult its own notes, the
platform is at ceiling on the assertive-accounting items for all three
personas, including the two reasons that never landed in c7-c9. The
only sub-2 items are debit/credit (the class's, by decision) and one
learner declining to cite. Read c10's own-words section before trusting
this; and note the caveat below.

Caveat: c10's answers came from the *compacted* learning session with
notes appended; the fresh-session exam path was validated afterwards
by re-sitting s101's exam on a copy (`runs/s101-resit`): 2 on every item but de1 (1), evidence 58/62 with 56 from notes. The path works.
The next cohort (c11) will be the first to run the fresh-session exam
end to end:

    cd study && ./run_cohort.sh c11 "s111:novice-business-undergrad s112:traditional-intro-accounting s113:hasty-sophomore" --max-turns 260

**Where Matt left it (2026-09-08).** He is walking the whole tutorial
himself in choochoo's checkout over Tramp, editing `episodes.cljs` with
choochoo's shadow watch hot-reloading the page (a fresh test user at the
gate shows "Walk me through it"; a compile error shows as a red overlay;
`.clj` text needs `./restart-backend.sh` there). When done: commit and
push **from choochoo**, `git pull --ff-only` here, then
`bb study/dump_content.clj` here so the headless learners see the same
words, and update `TUTORIAL-EPISODES.md` by hand. Then c11 (command
above) if a change needs measuring. Nothing is running anywhere.

### c9 (on round two), what was real

- Every learner met the cash sale in level 0 and the credit sale in
  level 1; the owed-pattern gate retested every miss before passing
  (the novice missed two in one round and got both back). Sale with
  COGS (de4) went 2/2/2 (c8: 2/2/0).
- The quick check was answered right, first time, by all three, and the
  transcripts show the reason articulated on the spot. What the
  post-test then said about it is the instrument (above).
- Two real platform faults, fixed in this commit: the `requires`
  direction defaulted from "goods out" alone, so a prepaid rendered
  "the business must provide a service to InsuranceCo" (now: provided
  and not received -> still to receive; received and not provided ->
  still to provide, both clients); and the parameter hint "For Expects:
  Action should be Receive" read as a rule fragment (now: "the business
  is the one to receive here").
- Cost flow (aa6) was 1/1/1 because all three answered only the sale
  half of a two-part question; the item could be split. Not changed.
- Both the novice and hasty personas failed their "known" calibration
  probes this run (0/2, 0/1): haiku variance in the persona, worth
  watching but not a platform matter.

### Round two (from c8), deployed as 8a6a3be

A `:choose` micro-check after Owner's Capital; `:cash-sale` at level 0
and the level's own unserved patterns first; resellers get shop
services; ink-episode copy, "leave allows off", the no-batch rule.

### Round one (from c7), deployed as 2ac5479

The active "decided earlier" step (`:pick-event`); Owner's Capital
requires a who; episode-1 reasons said once; owed drill patterns;
smaller copy and text-client fixes. Verified by API, smoke walk and
the browser pass (44/44, 9/9) at each round.

Verified this round: compile clean; smoke walk end to end locally; the requires direction and the new hint wording checked by API.

Left alone on purpose: the post-test's novel item is not drilled (it is
a transfer item); counterparty names are free text and not validated;
service quantity is not validated.

Matt has a TODO (org, Research, scheduled 2026-09-07) to walk the whole
tutorial in the browser himself and make final changes.

## Running it

Everything runs on **choochoo** (`ssh choochoo`, `~/clojure/aalp`), which
is the pilot host. The local clone at `~/Dropbox/clojure/aalp` is the
working master; GitHub `origin` tracks it commit for commit.

    http://choochoo.dyn.gsu.edu:8081     the app
    http://choochoo.dyn.gsu.edu:3000/api the backend

Deploy: commit, push, then on choochoo `git pull --ff-only origin master`.
The shadow-cljs watch picks up `.cljs` changes on its own; a `.clj`
change needs `./restart-backend.sh`.

**Headless learners** live in `study/` (README there) and run on the
`learner-lab` skill (`~/.claude/skills/learner-lab`, from system-configs),
which adds a knowledge firewall: calibration probes before the platform,
a gatekeeper on every turn, and post-tests that score only what the
learner can quote from a screen. They are the fastest way to find out
whether a change teaches:

    bb study/dump_content.clj                       # refresh the copy they see
    cd study && ./run_cohort.sh c8 "s81:novice-business-undergrad s82:traditional-intro-accounting" --max-turns 260
    python3 smoke_walk.py                           # scripted perfect student, no model

Each student is a `claude -p` session with no tools and a replaced system
prompt, so it sees only the screen; the text-mode client mirrors the
guided-mode path and `api.cljs` payloads. Read `runs/<id>/transcript.md`
before trusting a grade. Test users are `<id>@study.test`. A cohort of
four on haiku takes ~35 min and counts against the Claude subscription
(cohort c2's post-tests hit the session limit and were re-sat by
`study/runs/resume-c2.sh`; `--resume-assess SID` does that for any run).

The local machine cannot reach the shared transactor, but the backend
runs on an in-memory Datomic when `DATOMIC_DB_PASSWORD` is unset
(`AALP_DB=mem ./restart-backend.sh`), enough for the scripted walk and
the browser pass. Local is otherwise for editing, compiling and the
conformance harness:

    npx shadow-cljs compile app
    DATOMIC_DB_PASSWORD=dummy clojure -M:test -e \
      "(require 'assertive-app.je-conformance) (assertive-app.je-conformance/report)"

Two operational traps, both cost an hour each:
- `ssh host 'cmd &'` hangs the channel waiting on the backgrounded
  process's file descriptors. Use `ssh -n` and redirect everything.
- `restart-backend.sh` used to kill shadow-cljs, because `lsof -i:3000`
  without `-sTCP:LISTEN` matches processes holding *client* connections
  and shadow proxies `/api` there. Fixed on choochoo, with a `.bak`
  beside it. **The script is not in git** (it holds credentials), so a
  recreated copy will reintroduce the bug.

## What the system now believes

The through-line of this work: **journal entries are derived from
assertions, and nothing else is a source of truth.**

- `je_derive.clj` is the single authority for which lines exist and what
  they are worth. Nothing downstream re-derives an amount or parses one
  out of a display string.
- Amounts are unit-typed engine quantities, so a physical count can never
  be spent as money. `resolve-amount` admits only monetary denominations.
- **Positions are read off the chain, never asserted.** Raw materials,
  work in process, finished goods, capital — all resolved at query time
  by `chain.clj` from what the record says happened. `nil` means the
  record underspecifies the thing, which is the honest answer and where
  the student has work to do.
- **What a thing IS cannot be looked up.** The item catalogue is gone
  from position resolution: a printer bought by a machine reseller is
  inventory, and it is the same printer. Capital is capital because the
  record shows it enabling a transformation without being consumed.
- **Cost is a query.** Cost of goods sold comes from the events that
  acquired or produced the goods, weighted average, in one named place
  (`cost_basis.clj`). FIFO would collect the same events and report a
  different figure; both are expressible.
- **The record refuses what it cannot bear.** You can only provide what
  you have — present tense only; nested under `expects`/`allows` it is a
  claim about the future and constrains nothing. Production needs
  materials and a capability. A lot cannot supply more than it has, or
  goods it does not hold. Every refusal carries a message.
- **Matching is an act, not a consequence.** Recognizing revenue raises
  the question of what the goods cost; it does not answer it. The cost
  lines stay unpriced until the student identifies the lot, and in the
  Guided Year the books do not move on until they have. The obligation
  is read off the ledger, never stored.
- **Labels are a translation, not data.** Renaming an account changes
  nothing about what was asserted.

## What the first two cohorts found (2026-09-03)

Cohort c1 ran against the platform as it stood that morning; c2 after
the fixes below. Reports: `study/runs/report-c1.md`, `report-c2.md`.

- **The walkthrough teaches.** All eight students finished it; post-only
  items (why Owner's Capital, what `allows` decides, inherited Raw
  Materials, recorded-but-not-reflected, production without a
  counterparty) scored 2/2 almost everywhere; debit/credit meaning rose
  from 0.5 to 1.75 mean. Two copy points survived into c2's transcripts
  and are now fixed: the sentence builder said "SP receives ... from
  SP" right after episode one had separated SP from the business
  (subject is now "the business"), and episode two never named the
  printer's vendor.
- **The drill did not.** In c1, 0 of 43 practice submissions were right:
  the practice problem is a sentence with no paragraph, so positions
  read off the chain could never be met, the equipment key lacked the
  `allows` its classification demanded, half the level-1 problems could
  not be generated (a marker value counted as an option list), and
  `:any` was compared literally. Fixed in `4d57ab6`; in c2 all 20
  level-0 submissions were right and every student streak-passed.
- **Level 1 was unanswerable in the browser** (c2): nothing set `action`
  or `unit` on `requires`/`expects`, and every level-1 classification
  requires both. Fixed in `a10e250` -- defaults on add, a visible unit
  control. Cohort c3 then passed level 1: all three students streak-
  passed both drills and finished the path; the one recurring miss was
  the printer on credit, which did not permit `allows` (fixed, `892d536`).
- **What c3 says about teaching, with the drill working**
  (`study/runs/report-c3.md`). Post-only assertive-accounting items were
  2/2 for the novice and hasty personas. The traditional-accounting
  persona scored 0 on inherited classification and cost flow: the item
  dropdown said "(raw materials for production)", so they concluded the
  system "has a lookup table" (labels are bare names now), and the drill's
  sale narrative says "the t-shirts cost $250 to produce", so cost looked
  like it came from the problem text rather than the record. Both students
  and the analyst note that debit/credit is taught only by example, never
  as a convention; that `requires` never says whose promise it is; that
  services and intangibles never appear, so the novel-transfer item is a
  guess; and that an unfinished walkthrough line showed $3,000 from the
  guided day underneath (fixed). The ink lesson and the drill key
  disagreed; resolved by multi-input `allows`, see open question 0.
- **A fresh business could not print.** Episode 3 never bought ink, so
  episode 4's production was refused and episode 5's cost was unpriced;
  the hand verification in the morning had ink in a ledger. There is an
  ink episode now, and `chain/on-hand` reads multi-flow consumes/creates.
- **Students do not stop.** Given an unpassable drill, three of four
  haiku students eventually refused to continue rather than leave; they
  now have a quit action. The persona firewall leaks: three "novices"
  wrote correct journal entries on the pre-test. Post-only items and the
  think-aloud are the trustworthy signal.

## Decided 2026-09-04 (Matt), and built

- **Practice is a mini-game about other companies.** Every practice
  problem names one of eight businesses and carries that company's own
  small record (funded, a press that takes shirts and ink, materials at
  known prices, a batch printed). The client sends the record back with
  each derivation and answer, so the panel and the grader read the same
  paragraph; sale and production numbers are drawn from what the company
  holds and the narrative states the cost the record will derive. Nothing
  carries over between problems; the walkthrough stays a lesson, SP's
  ledger starts with the Guided Year. The two work-in-process templates
  are gone.
- **Account texts say what a thing IS, not which side it sits on.** The
  position texts and the cash rules explain future use and what is left
  afterwards; the level-0 tutorial no longer teaches "receive = debit".
  Debits and credits belong to the accounting equation and the class.
- **Provides and receives are the business's own actions, always.** A sale
  on credit is `requires: receives money`; the obligation sentence says
  "the business must provide ... to X -- a debt it owes" or "the business
  is to receive ... from X -- a claim it holds".
- **A design and a service.** `logo-design` (an intangible; capital by the
  printer's reasoning, labelled Design (Intangible Asset)) and a
  `service-unit` denomination (Services Expense: used up as done, nothing
  kept). Two classifications, two level-0 templates, two walkthrough
  episodes: eight episodes now. The post-test's novel item is an
  accountant's bill.
- **`allows` consumes a list**, as in the research example.

- **The chain is shown and named.** Every event carries an identifier;
  the chain (the walkthrough's episodes, or a practice company's record)
  is listed beside the sentence builder and under the narrative, and the
  strip reads "In the chain, not on the entry".
- **Two resellers among the practice companies.** No press: their blank
  shirts are finished goods because the chain shows them bought and sold
  on, a purchase there is `merchandise-purchase`, and revenue and cost
  of goods sold ask the position of what was provided rather than naming
  an item. Companies have blurbs; common narratives have variants.
- **Cost by query.** A goods-out flow may carry `from-event`, the id of
  the batch; the cost basis prices those units at that batch's cost
  (specific identification), else the weighted average. The derivation
  returns `:batches`, the sentence builder offers them on a goods-out
  line, and the sale episode asks the student to find the four shirts.
- **The side of a line as a consequence.** Every rule text ends with the
  direction the assertions give and the kind of thing it is, joined by
  the one convention the class supplies. Episode one states it once.
- **Expects is the probability.** The level-1 tutorial and quiz ask "do
  we want a probability here?" instead of "who controls it"; a prepaid
  permits `requires`; a prepaid derives Prepaid Expense.
- **The `allows` experiment is a required step**, episodes open with
  their date, the buyer is Campus Boutique.

- **Expects is optional on the business's own promises** (credit
  purchases, customer advances): both are logically acceptable and we
  teach no policy. Under 100% on your own promise the strip says it is
  about the business, not the counterparty -- the example's red flag.
- **The `allows` hint is the lesson**, prepayments say how many shirts,
  resellers are half the eligible practice problems.

Cohorts c4 and c5 ran on the earlier parts (all finished the path; c5's
level-1 rounds were 21 of 27 with conceptual misses -- a design without
`allows`, a prepaid recorded as received, `expects` on the wrong side).
c5 moved cost-flow to 2/2 for everyone (the batch query) and the
traditional persona to 2/2 on inherited classification (the reseller).
**2026-09-05.** Everything on the improvement list is built: seven
episodes (servicing beside the design), the account-name question in
episode two, the closing transition, sticky step notes, holdings by
batch under the chain, resellers on credit, patterns-not-yet-served
first, the pre-submit peek, `is-allowed-by` pointing at the event,
batch links on production inputs, the backend on in-memory Datomic
without a password, `restart-backend.sh` in git reading
`~/.config/aalp/env`, no oracle conflicts (24 match), level-5 adjusting
entries deriving from `reports`. A **headless-browser pass**
(`study/browser/`) on the real page then found and fixed a second
sentence renderer still saying "SP", a unit sub-menu with no service
option (the servicing step was impossible in the browser), a
multi-flow drill-down that crashed the panel, and "Status: correct";
the practice-mode level/mode selectors are hidden in the Guided Year.
34 of 35 walkthrough checks and 9 of 9 drill checks pass.

**Cohort c7 (2026-09-05) was the first through the learner-lab firewall**
(`study/runs/report-c7.md`): calibration clean for all three (a probe
that any intro student could answer was rewritten first), gatekeeper
rewrites 10/174, 2/169, 6/187, post-test quotes verified 58/69, 46/59,
62/68. All three finished the path; level-1 rounds 5/5, 5/5 and 13/10.
With no training knowledge to lean on, the novice scored 0 on what a
journal entry is, 0→1 on why it balances, 1 on why Owner's Capital, and
0 on how the record knew shirts were materials -- each time saying "the
screens never explained why". The traditional and hasty learners got
those. Cost flow (the batch query) and asset-vs-expense were 2/2 for
everyone. Read: the walkthrough's one-line reasons are enough for a
learner who can connect them to prior knowledge and not for one who
cannot; the reasons that landed for everyone were the ones the learner
had to DO something with (find the batch). The candidate fix is the
same move for "decided earlier": a step that has the learner pick, in
the chain, the event that decided today's account.

c6 ran on all of it: every student finished the path and every
post-test item was 2/2 for all three -- the first cohort at ceiling.
The remaining complaint is the novice's: debits and credits are shown,
not explained; that is the class's material by decision. Next:

    cd study && ./run_cohort.sh c7 "s71:novice:haiku s72:trad:haiku s73:hasty:haiku" --max-turns 280

## Conformance (the oracle)

`test/assertive_app/je_conformance.clj`. The 45 hand-written
`:journal-entry` templates are no longer a rival producer; they are the
oracle. Current state, 43 classifications:

    24 match   11 partial   12 gap   0 conflict   0 amount violations   (of 47)

- **conflict** = the rulebook derives an account the template does not
  name. All three are the template disagreeing with its own assertions:
  `employment-under-law` (credits Wages Payable while asserting
  `provides` money, which is Cash), `sale-under-ucc` (omits the cost pair
  its own assertions produce), `stock-issuance` (derives Owner's Capital
  where the template says Common Stock — the same residual position under
  a different entity form, a labelling question).
- **partial / gap** = the rulebook build-out queue, by level.

## The curriculum

**Process teaches; pattern trains.** The walkthrough follows SP's
business in order; the drill stays organised by pattern with fresh
scenarios and keeps all the ALEKS mechanics (test-out, 5-streak, worked
examples, stuck detection, time-on-task).

Eight episodes in `src/cljs/assertive_app/episodes.cljs`, copy in
`TUTORIAL-EPISODES.md`:

| # | episode | new assertions |
|---|---------|----------------|
| 1 | the business is funded | has-date, receives, provides, has-counterparty |
| 2 | SP buys a printer | allows |
| 3 | SP buys shirts and ink | — none — |
| 4 | SP prints shirts | consumes, creates, is-allowed-by |
| 5 | SP sells shirts | — none — |

Two of the five introduce no new assertions and still produce accounts
the student has not seen. That is the framework's claim arriving as the
shape of the curriculum.

A step is `:say / :do / :then` — one sentence setting up one action, the
action, one sentence reading back what appeared. The `:then` is withheld
until the step is done, because it talks about what is now on screen.
`:palette` decides what is offered at each step, so concepts arrive one
at a time.

Tone (Matt's): short and conversational, "do this. Good. Now do that."
Friendly, not babyish. **Do not bash double-entry** — the class teaches
it. "Recorded but not reflected" is the *monetary unit assumption* doing
its job, which is what makes entries addable; the assertion layer keeps
track of the rest.

## Verified working, by hand in the browser

All five episodes, end to end:

    ep1  DR Cash 20,000 / CR Owner's Capital 20,000; the 200 ownership
         units recorded but not reflected
    ep2  printer -> Equipment (Fixed Asset), and only because `allows`
         said what it is for
    ep3  blank shirts -> Raw Materials Inventory, drill-down showing
         "DECIDED EARLIER 2026-01-02 you said this turns blank-tshirts
         into printed-tshirts"
    ep3b ink -> "(not yet classified)" until it is used (see open question 0)
    ep4  CR Raw Materials 50 + CR Raw Materials 10 / DR Finished Goods 60
    ep5  DR Cash 100 / CR Revenue 100, DR COGS 24 / CR Finished Goods 24

The 24 is four shirts at the 6 each that flowed from ep4 from ep3.
Nothing typed. No constraint violations anywhere in the chain. Re-verified
against choochoo by `study/smoke_walk.py` (fresh user, empty ledger) on
2026-09-03 evening.

## Open questions, in rough priority order

0. **Resolved (2026-09-03, Matt):** `allows` now consumes a list, as the
   research example does -- `{:consumes-items ["blank-tshirts"
   "ink-cartridges"] :creates-item "printed-tshirts"}` -- so ink is Raw
   Materials the day it is bought. A lone `:consumes-item` in an older
   record is still read as the one-element case. Still open: in the drill
   the derived panel shows "(not yet classified)" for shirts while the
   feedback says Raw Materials, because `/api/derive-je` has no paragraph
   either. Options: give the drill a canonical SP paragraph as
   `prior-events` (numbers in sale problems will not fit one), or let a
   standalone derivation fall back to the catalogue in one named place.
0b. **Level-2 production keys** (`production-raw-to-wip`,
   `production-wip-to-finished`) grade themselves wrong, and
   `production-direct`'s narrative leaves `{quantity-consumed}` unfilled.
   The level-3 drill serves them.

1. **Equity wants a verb the vocabulary does not have.** `provides
   ownership-units` is kept deliberately — the certificate does go to the
   shareholder, and without it equity is defined purely by absence, which
   is fragile. But the business did not *have* 200 units and hand them
   over; it brought them into existence. Debt is a promise and `requires`
   carries it. Equity enables and requires and does several things at
   once. Simplifying is right for an intro class; the full chain would
   suit a business law course.
2. **The rulebook build-out queue** — 18 gaps and 11 partials above.
   L5 adjusting entries are all reachable by students today and produce
   a template entry with a blank amount while the panel says nothing
   matches. That inconsistency is the one students would actually hit.
3. **Category-units still in specs**: `intellectual-property`,
   `service-output`. Not obviously physical flows; may want their own
   denominations the way `ownership-units` got one.
4. **`capability-acquisition` vs `cash-equipment-purchase`** now overlap
   — both are an equipment purchase with `allows`. One should absorb the
   other.
5. **Episodes are not recorded to the ledger.** The walkthrough carries
   its own chain and sends it as `:prior-events`. If the walkthrough
   becomes the student's actual Year 1 recording, that changes.
6. **The simulation/"game" is set aside** for the pilot, by decision,
   but it now enforces cost matching like the Guided Year: one shared
   implementation (`simulation/unmatched-costs`, `costing-payload`,
   `submit-costing!`), reported by `/api/simulation/state` and refused
   by `start-action` and `advance-period`. Its statements have still not
   been exercised end to end since the derivation rework.
7. **Year 1 has no sale, so the Guided Year gate is unreachable as
   scripted.** The mechanism is proven in Year 2 (see above), but the
   eight-day script never sells anything. Adding a sale day would both
   exercise the gate and close the gap cohort notes keep reporting —
   learners reaching the post-test having never met a sale.
8. **Cost-flow policy is still weighted average**, in one named place
   (`cost_basis.clj`), with specific identification available when a lot
   is named — which is now always, for student sales. FIFO would collect
   the same events and report a different figure. Worth deciding whether
   students should ever meet more than one policy.

## Related, outside this repo

- `~/Dropbox/clojure/rephrase` (github.com/drdebit/rephrase), 2026-10-24:
  canonical events rendered as English from a lexicon, `.cljc`, no
  dependencies. Candidate replacement for `classification/render-sentence`
  and the `:sentence` templates. See the note at the top of
  SENTENCE-BUILDER-DESIGN.md.

## Things that look like bugs and are not

- A **hidden Chrome tab** freezes `requestAnimationFrame`, so Reagent
  never repaints and screenshots time out; it also clamps `setTimeout`,
  so the debounced derivation takes ~5s instead of 250ms. Both are
  automation artifacts. Drive the DOM with `javascript_tool`, call
  `reagent.core.flush()` after clicks, and read state on the *next* tool
  call — reads lag one call behind.
