(ns assertive-app.episodes
  "The walkthrough: SP's business, in the order it happens.

   The teaching spine is the business, not the vocabulary, because the
   record already enforces the order -- you cannot provide money you have
   not raised, hold inventory with nothing to use it for, produce without
   materials, or sell what you have not made.

   A step is say / do / then, mirroring the rhythm of a notebook cell:
   a sentence setting up one action, the action, and a sentence reading
   back what appeared. Most steps ask for exactly one assertion. Some ask
   for nothing at all and only say something -- the walkthrough is not an
   examination, and the drill is where mastery is checked.

   :palette is what the student may add at that point. Assertions arrive
   when the business needs them rather than all at once.")

;; ---------------------------------------------------------------------------
;; Step completion
;; ---------------------------------------------------------------------------

(defn- has-params?
  [selected code params]
  (when-let [sel (get selected (keyword code))]
    (every? (fn [[k v]] (= (get sel k) v)) params)))

(defn- has-items?
  "Does the assertion carry a flow of each of these items? A step that
   asks for two inputs is not done with one."
  [selected code items]
  (let [sel   (get selected (keyword code))
        flows (cond (sequential? sel) sel (map? sel) [sel] :else [])
        have  (set (keep #(some-> (:physical-item %) name) flows))]
    (every? #(contains? have %) items)))

(defn step-complete?
  "Has the student done what this step asked? Steps with no :do are
   complete as soon as they are read.

   `wt` is the walkthrough's own state (state/walkthrough): a step that
   asks for something other than an assertion -- pointing at an event in
   the chain -- is completed there, not in the sentence."
  ([step selected] (step-complete? step selected nil))
  ([step selected wt]
   (let [{:keys [kind code params event-ids answer]} (:do step)]
     (case kind
       nil        true
       :read      true
       :set-date  (contains? selected :has-date)
       ;; Switching an assertion off is the step: the explanation is about
       ;; what disappears, and it makes no sense until it has.
       :remove    (not (contains? selected code))
       :assert    (boolean (and (has-params? selected code (or params {}))
                               (has-items? selected code (:items (:do step)))))
       ;; Pointing at the event in the chain that decided today's account.
       ;; Cohort c7: the reasons that landed for every learner were the
       ;; ones they had to DO something with (find the batch); the ones
       ;; only told ("decided earlier") did not land for the novice.
       :pick-event (contains? (set (map name event-ids)) (:picked wt))
       ;; A one-question check on a reason just given. Cohort c8: the
       ;; equity-vs-revenue reason, said once in a paragraph, was skimmed
       ;; or forgotten by all three learners; a reason the learner has to
       ;; answer for is one they have to read.
       :choose     (= answer (:picked wt))
       true))))

(defn event-id-for
  "The identifier the event built in this episode gets when it joins the
   chain: the episode's id, unless a :new-event step inside the episode
   started a second one, in which case the latest such step names it."
  [ep]
  (name (or (some :event-id (:steps ep)) (:id ep))))

;; ---------------------------------------------------------------------------
;; The episodes
;; ---------------------------------------------------------------------------

(def episodes
  [{:id :funding
    ;; Which level's vocabulary this episode draws on -- the
    ;; orientation is level-scoped and the walkthrough is episode-scoped,
    ;; and this is what lets one renderer serve both.
    :level 0
    :title "The business is funded"
    :palette #{:has-date :receives :provides :has-counterparty}
    :steps
    [{:say "SP the person and SP's T-Shirts the business are two different things. The business has its own money, owes its own debts, and keeps its own books."
      :then "That separation is why any of this works. If they were the same, \"SP puts money in\" would just be somebody moving money between their own pockets."}

     {:say "Here's the part to hold on to: you are keeping the business's books."
      :then "Every assertion you make is the business saying what happened to it. When the business receives $20,000, that's money arriving — even though the person who handed it over is $20,000 poorer."}

     {:say "It's January 1st, 2026, and today the business is funded. SP puts in $20,000. Let's record it. Every event starts with when it happened."
      :do {:kind :set-date}
      :then "Good. That's an assertion — a plain statement about the world. True, but on its own it doesn't say much."}

     {:say "The business received $20,000. Say so."
      :do {:kind :assert :code :receives :params {:unit "monetary-unit"}}
      :then "One line: Cash, $20,000, on the left. DR is short for debit, the left side; CR for credit, the right. Cash is an asset — money the business holds, which it can put to any future use. And on the right, a gap with a question in it. Money arrived, but the record does not yet know who from, so it cannot say whose claim this is."}

     {:say "So say who. The money came from SP."
      :do {:kind :assert :code :has-counterparty}
      :then "Still a gap. The who never gets a line of its own: it says whose claim or whose debt a line is, never what the line is. What the record still does not know is what the business gave for the money."}

     ;; Common Stock is an exchange for ownership (Matt, 2026-10-06), and
     ;; the entry stays open until the units are provided. This step used
     ;; to come last, after text that said Common Stock had already
     ;; appeared; cohort c12 watched a gap the screens called balanced.
     {:say "The business didn't get that money for nothing. SP received 200 ownership units in return — the certificate, the stake, the thing that says how much of the business is theirs. Say that: the business provided them."
      :do {:kind :assert :code :provides :params {:unit "ownership-units"}}
      :then "Common Stock, on the right. The business gave a share of itself for the money. That share is a claim by SP on whatever the business has, and the business made no promise to pay it back, so it is equity and not a debt. An exchange like any other: cash received, ownership provided."}

     {:say "Quick check. What would have made that credit Revenue instead of Common Stock?"
      :do {:kind :choose
           :options ["Saying who the money came from"
                     "Shirts going out to them in exchange for it, instead of ownership units"
                     "A bigger amount"]
           :answer 1}
      :miss "Not that. Look at what the record says the business provided."
      :then "Shirts going out. Revenue is goods or services provided to a customer for money; you will see it appear in the last episode, and you won't have to ask for it. A loan would be money received with a promise to pay it back beside it. Here what the business provided was ownership, so the credit is the owner's claim."}

     {:say "Now the balance. Both lines say $20,000, and they always will."
      :then "An entry is one event measured once, in money, from two sides — what the business now has, and where it came from. That is why an entry balances, and the ✓ is checking that you described one event. This two-line record is what accountants call a journal entry. Which line goes on the left and which on the right follows a rule, and the next few screens are the whole of it. The platform applies the rule for you, but you will read entries all through this course, so it is worth five minutes now."}

     ;; The primer. Cohort c11: a learner who arrived knowing the rule
     ;; left restating it as "what comes in is debited", which fails for
     ;; a liability paid down and for revenue. Tested first as a handout
     ;; (study/primer, 2026-12-10); the two checks below are the items
     ;; that moved most there.
     {:say "Every line of an entry names an account, and every account is one of five kinds."
      :then "An *asset* is something the business has: cash, a printer, shirts, money customers owe it. A *liability* is something it owes: an unpaid bill, a loan. *Equity* is the owners' claim: what would be left of the assets after the liabilities were paid. *Revenue* is what the business earns by providing goods or services to customers, and it makes equity larger. An *expense* is what it uses up to earn that, and it makes equity smaller. Everything the business has is claimed by a lender or an owner, so assets always equal liabilities plus equity. Today: $20,000 of Cash, an asset, and $20,000 of Common Stock, equity."}

     {:say "Debit means the left side of an entry and credit means the right. That is all the words mean. Neither is good or bad, and neither means money in or money out."
      :then "Each kind of account has a home side. An account gets larger on its home side and smaller on the other. Assets and expenses have the left as home: a debit makes them larger, a credit smaller. Liabilities, equity and revenue have the right as home: a credit makes them larger, a debit smaller. Revenue sits with equity because revenue adds to the owners' claim. An expense takes away from that claim, so it sits on the opposite side. Today's entry: Cash, an asset, got larger, so it is a debit. Common Stock, equity, got larger, so it is a credit."}

     {:say "Check. Next month the business pays a $500 bill it owed a supplier. The amount it owes, a liability, gets smaller. Which side does that line go on?"
      :do {:kind :choose
           :options ["Debit: a liability gets smaller on the left"
                     "Credit: money went out"
                     "Neither: nothing came in, so there is no debit"]
           :answer 0}
      :miss "Not that. Ask what kind of account it is and whether it got larger or smaller. A liability's home side is credit, and this one got smaller."
      :then "Debit. Nothing came into the business, and there is still a debit: the debt got smaller, and a liability gets smaller on the left. The other line is Cash, an asset getting smaller, a credit. So \"a debit is what came in\" is a shortcut. It works when a thing arrives, like today's cash, and it fails here. What always works is two questions: what kind of account, and did it get larger or smaller?"}

     {:say "One more. The business prints shirts for a customer and is paid $500 cash. Cash is debited, and the other line is Revenue. Why is revenue a credit?"
      :do {:kind :choose
           :options ["Because the shirts went out"
                     "Because revenue makes the owners' claim larger, and equity gets larger on the right"
                     "Because the entry has to balance"]
           :answer 1}
      :miss "Not that. Revenue is not a thing that left the business. Ask whose claim on the business got larger."
      :then "Revenue adds to equity, and equity's home side is the right. The shirts going out are a separate pair of lines, which you will meet in the last episode: the shirts leave inventory, a credit, and their cost becomes an expense, a debit."}

     {:say "Last piece: where entries go. Every line is copied to its account, and each account keeps a running balance."
      :then "Two statements are made from those balances. The *income statement* covers a period: revenue less expenses is net income. The *balance sheet* is taken on one date: assets on one side, liabilities and equity on the other, with the period's net income added to equity. It balances because every entry did. A later lesson builds both from the record you keep here."}

     {:say "One more look, at the chain on the left. The chain is everything the business has said, and it grows with every episode. The entry is what double-entry can measure of the chain, in money."
      :do {:kind :read}
      :then "The entry says $20,000 twice and never says 200. A count of units is not an amount of money, so no line can carry it — that's the monetary unit assumption, and it's what keeps every entry addable and comparable. The 200 stays in the chain, and percentages are worked out from it later; when a second person invests, the who on each event is what keeps the two of them apart. The chain holds more than the entry measures."}]}

   {:id :printer
    ;; Which level's vocabulary this episode draws on -- the
    ;; orientation is level-scoped and the walkthrough is episode-scoped,
    ;; and this is what lets one renderer serve both.
    :level 0
    :title "SP buys a printer"
    :palette #{:has-date :provides :receives :has-counterparty :allows}
    :steps
    [{:say "January 2nd. The business has $20,000, and today it spends $3,000 on a t-shirt printer. Start with when."
      :do {:kind :set-date}}

     {:say "The business paid $3,000. Say so."
      :do {:kind :assert :code :provides :params {:unit "monetary-unit"}}
      :then "Cash again, but on the credit side this time. Money leaving is a credit. You didn't pick that — it followed from what you said."}

     {:say "Something has to balance it. What did the business get?"
      :do {:kind :assert :code :receives :params {:unit "physical-unit"}}
      :then "Hmm. Still not finished. The record knows the business got a printer. It doesn't know what to call it."}

     {:say "Here's the interesting part. A printer isn't automatically equipment. A shop that resells printers would call the very same machine inventory. So the record has to say what this one is for."
      :then "Nothing to do yet — just worth knowing before the next step."}

     {:say "SP bought it to turn blank t-shirts and ink into printed ones. Say that: add Allows, choose *make things with it, and still have it*, then both inputs and what comes out."
      :do {:kind :assert :code :allows}
      :then "There it is. Equipment. Not because printers are equipment — because you said this one is productive."}

     {:say "Who did the business buy it from? The shop was PrinterWorld."
      :do {:kind :assert :code :has-counterparty}
      :then "Good. It balances, and every line came from something you said."}

     {:say "Try something. Take `allows` off — the × beside it — and leave it off for a moment. Watch the entry."
      :do {:kind :remove :code :allows}
      :then "Equipment disappears. The record stopped saying what the machine is for, so it stopped knowing what to call it. Leave it off; the next step puts it back."}

     {:say "Now put it back: + Add Assertion, Allows, *make things with it, and still have it*, the same two inputs and output."
      :do {:kind :assert :code :allows}
      :then "And it's back. Nothing about the printer changed; what the record says about it did. That is the whole trick, and you will see it again."}

     {:say "One thing to hold on to before moving on. Every account name is an answer to the same question: what is this thing for, and what is left afterward?"
      :then "Cash is money the business holds — an asset, because it can be put to any future use. The printer is held to make things and is still there afterward: Equipment. Shirts will be held to be consumed making printed ones: Raw Materials. Money spent on a repair buys nothing that lasts: an expense. The record can only name a thing once it knows what it is for, and you are the one who says so."}

     {:say "Next, a design to print — and then blank t-shirts."
      :then "Because of what you said today, the record already knows what the printer takes. What the shirts are for, the shirts' own purchase will say."}]}

   ;; The same lesson as the printer, on something with no weight: a
   ;; design is an asset because the record says what it is for and it
   ;; is not used up by that use. Sits between the printer and the
   ;; shirts so `allows` is seen twice in a row on two different things.
   {:id :design
    ;; Which level's vocabulary this episode draws on -- the
    ;; orientation is level-scoped and the walkthrough is episode-scoped,
    ;; and this is what lets one renderer serve both.
    :level 2
    :title "SP buys a design, and the printer is serviced"
    :palette #{:has-date :provides :receives :has-counterparty :allows}
    :steps
    [{:say "January 3rd. A printer prints something, so today SP pays a designer $400 for a logo to put on the shirts. When?"
      :do {:kind :set-date}}

     {:say "The business paid $400."
      :do {:kind :assert :code :provides :params {:unit "monetary-unit"}}}

     {:say "And received a design — one logo. A design is not a physical thing: what SP now has is the right to use it. So this time add Receives and choose *intellectual property*, not physical units, then pick the logo design."
      ;; The denomination is what later separates this from equipment:
      ;; chain/position-account reads it. Cohort c11: with physical
      ;; units asked for here, all three learners saw Equipment where
      ;; the text said Intangible Asset.
      :do {:kind :assert :code :receives :params {:unit "intellectual-property"}}
      :then "Not yet classified, again. A design isn't automatically anything. A design studio would sell it on; the record has to hear what SP will do with it."}

     {:say "SP bought it to print on blank shirts, with ink, making printed ones. Same as the printer: say what it allows — making things with it, and still having it."
      :do {:kind :assert :code :allows}
      :then "Design (Intangible Asset). Intangible because you said it is intellectual property, with no physical substance; had you said physical units, the record would have called it Equipment. An asset for exactly the reason the printer was: it makes printed shirts possible, and it is still there after every shirt. Kept for a future use, not used up by it. That is what \"asset\" means."}

     {:say "Who did the business pay? Ada Okafor, the designer."
      :do {:kind :assert :code :has-counterparty}
      :then "Balanced. Two very different things, one reason, one account family."}

     ;; The other answer to "what is left afterward?": nothing. A second
     ;; event in the same episode, so the contrast sits beside the design
     ;; rather than a whole episode later.
     {:say "Same afternoon, and the contrast. The printer needs a service: a technician from PrinterWorld comes out and SP pays $60. New event — start with when."
      :new-event true
      :event-id :service
      :do {:kind :set-date}}

     {:say "The business paid $60."
      :do {:kind :assert :code :provides :params {:unit "monetary-unit"}}}

     {:say "And received a service — work done for it. Pick \"Service\" as the unit."
      :do {:kind :assert :code :receives :params {:unit "service-unit"}}
      :then "Services Expense, straight away — no \"not yet classified\", no allows to add. A service is used up as it is done. Nothing is left to keep for a future use, so there is nothing to call an asset. That is what an expense is. Money went out for the design and for the servicing; one bought something that stays, one something that doesn't, and the record knows which because you said what each was for."}]}

   {:id :materials
    ;; Which level's vocabulary this episode draws on -- the
    ;; orientation is level-scoped and the walkthrough is episode-scoped,
    ;; and this is what lets one renderer serve both.
    :level 0
    :title "SP buys shirts and ink"
    :palette #{:has-date :provides :receives :has-counterparty :allows}
    :steps
    [{:say "January 4th. SP buys blank t-shirts to print on: $100 for twenty. Same shape as before: when, what went out, what came in, and who."
      :do {:kind :set-date}}

     {:say "The business paid $100."
      :do {:kind :assert :code :provides :params {:unit "monetary-unit"}}}

     {:say "And received twenty blank t-shirts."
      :do {:kind :assert :code :receives :params {:unit "physical-unit"}}
      :then "Not yet classified. Twenty blank shirts could be materials to print on, or goods to sell as they are, and nothing in this event says which. Open the line and it tells you so."}

     {:say "The record does already know one thing about blank shirts. Find the event in the chain on the left that says what turns blank t-shirts into printed ones, and click it."
      ;; Both the printer and the design say what blank shirts are for;
      ;; either is the right answer, and the printer came first.
      :do {:kind :pick-event :event-ids #{:printer :design}}
      :miss "Not that one. Look for an event that says what blank t-shirts are for."
      :then "The printer, on January 2nd — and the design, the day after, said the same. So the record knows what SP's printer takes. It does not know that these twenty shirts are for the printer: a shop with no printer in mind could buy the very same shirts to sell as they are."}

     {:say "So say it. What goods are depends on what the buyer intends, and every purchase of goods says what having them allows. SP bought these to print on, not to sell blank. Add Allows and choose *consume them making something*: printed t-shirts."
      :do {:kind :assert :code :allows :params {:action "consumes"}}
      :then "Raw Materials Inventory, on the shirts' own word. Twenty shirts are a stock: having them allows consuming twenty and no more, and each printing will draw on that. Had you chosen *provide them to customers as they are*, the same twenty shirts would be Merchandise Inventory. From here on, a purchase of goods always says this."}

     {:say "Finish it off: who sold them? TextileDirect."
      :do {:kind :assert :code :has-counterparty}
      :then "Done. And you learned no new assertions today — the same five you already had produced an account you hadn't seen."}]}

   ;; Ink gets its own entry because an episode builds one event, and the
   ;; printing that follows consumes ink as well as shirts. Without this
   ;; the record refuses the production event: you cannot use what you
   ;; never bought. Doing it twice also makes the point that raw
   ;; materials is about the role, not about shirts.
   {:id :ink
    ;; Which level's vocabulary this episode draws on -- the
    ;; orientation is level-scoped and the walkthrough is episode-scoped,
    ;; and this is what lets one renderer serve both.
    :level 0
    :title "SP buys ink"
    :palette #{:has-date :provides :receives :has-counterparty :allows}
    :steps
    [{:say "Same day, January 4th. Ink next, for the printer to print with — two cartridges for $20. You know the shape by now: when, what went out, what came in, who."
      :do {:kind :set-date}}

     {:say "The business paid $20."
      :do {:kind :assert :code :provides :params {:unit "monetary-unit"}}}

     {:say "And received two ink cartridges."
      :do {:kind :assert :code :receives :params {:unit "physical-unit"}}
      :then "Not yet classified, as the shirts were until you said what they were for."}

     {:say "So say it for the ink. SP bought it to print with, not to sell: add Allows, *consume them making something*, printed t-shirts."
      :do {:kind :assert :code :allows :params {:action "consumes"}}
      :then "Two cartridges, a stock of two. The printer says what it takes; each thing it takes says what having it allows. The two agree, and the record holds both."}

     {:say "And who sold it — InkMasters."
      :do {:kind :assert :code :has-counterparty}
      :then "Now the business has everything it needs to print."}]}

   {:id :production
    ;; Which level's vocabulary this episode draws on -- the
    ;; orientation is level-scoped and the walkthrough is episode-scoped,
    ;; and this is what lets one renderer serve both.
    :level 2
    :title "SP prints shirts"
    :palette #{:has-date :consumes :creates :is-allowed-by}
    :steps
    [{:say "January 5th. Nothing is bought or sold today: the business turns ten blank shirts and one ink cartridge into ten printed shirts. When did it happen?"
      :do {:kind :set-date}}

     ;; Both inputs, or the step is not done: the sale two episodes on
     ;; reads its $6 a shirt off this batch, $5 of shirt and $1 of ink.
     ;; Cohort c11: a learner who consumed only the shirts was told $24
     ;; beside an entry that said $20.
     {:say "Ten blank shirts and one ink cartridge were consumed. Say both: the shirts on one row, the ink on a second."
      :do {:kind :assert :code :consumes :items ["blank-tshirts" "ink-cartridges"]}
      :then "Raw Materials Inventory, on the credit side — the shirts and the ink left. And look at the amount: $60. You didn't type that. It's what the business paid for them: $50 for those ten shirts and $10 for the cartridge."}

     {:say "Ten printed shirts now exist that didn't before."
      :do {:kind :assert :code :creates}
      :then "Finished Goods Inventory. The new shirts are worth what went into them."}

     {:say "One more. What made this possible? Point at it in the chain: the event where the business bought the printer and said what it was for."
      :do {:kind :assert :code :is-allowed-by}
      :then "The printer. Notice there's no counterparty on this entry at all — nobody else was involved. Nothing entered or left the business; something inside it changed form."}]}

   {:id :sale
    ;; Which level's vocabulary this episode draws on -- the
    ;; orientation is level-scoped and the walkthrough is episode-scoped,
    ;; and this is what lets one renderer serve both.
    :level 0
    :title "SP sells shirts"
    :palette #{:has-date :provides :receives :has-counterparty}
    :steps
    [{:say "January 7th. Campus Boutique buys four printed shirts for $100. When?"
      :do {:kind :set-date}}

     {:say "Four shirts left the business."
      :do {:kind :assert :code :provides :params {:unit "physical-unit"}}}

     {:say "And $100 came in."
      :do {:kind :assert :code :receives :params {:unit "monetary-unit"}}}

     {:say "Say who bought them: Campus Boutique."
      :do {:kind :assert :code :has-counterparty}
      :then "Four lines now. Cash and Revenue — and notice you never asserted \"revenue\". It appeared because goods went out to somebody in exchange for money, and that pattern is what revenue means. You have been building up to this entry since episode one."}

     {:say "Look at the other two lines: Cost of Goods Sold, and Finished Goods going back down, $24. You never typed that number. Where did it come from? Which four shirts were these? Look in the chain for shirts the business can sell, and on the provides line pick the batch they came from."
      :do {:kind :assert :code :provides :params {:from-event "production"}}
      :then "Four of the ten printed on January 5th, at $6 each: $24. And the $6 was $5 of blank shirt bought on the 4th and $1 of ink. Open the Cost of Goods Sold line and the batch is named there. Nothing was typed; the cost was carried forward, event by event, from what the business paid. (If you don't name a batch, the record prices the shirts at the average cost of what is on hand.) No new assertions again — same vocabulary, new arrangement, two accounts you hadn't met."}

     {:say "That was SP's first week, as a lesson. What comes next is practice, on other people's businesses — each problem is a different company with its own chain, and nothing carries over. SP's own books start after that."
      :then "Same vocabulary throughout. Go and use it."}]}])

(def assertion-level
  "The level whose assertion vocabulary the walkthrough needs.

   The palette decides what a student is OFFERED at each step, but it can
   only narrow what is available, and availability is keyed to the level
   the student has reached. The walkthrough is a tour of the whole first
   year -- it reaches production by episode four -- so it needs the
   vocabulary of the last episode from the start, and lets the palette do
   the pedagogical narrowing."
  2)

(defn episode [idx] (get episodes idx))
(defn episode-count [] (count episodes))
(defn step [ep-idx st-idx] (get-in episodes [ep-idx :steps st-idx]))
(defn step-count [ep-idx] (count (:steps (episode ep-idx))))

(defn new-words
  "The assertions this episode adds to what the student could already
   say: its palette less every earlier episode's.

   Computed, never authored, so it cannot drift from what the sentence
   builder actually offers -- the palette IS what the builder offers.
   An empty result is the headline rather than a gap: an episode that
   adds no words and still produces an account the student has not seen
   is the framework's whole claim arriving as curriculum."
  [ep]
  (let [i (.indexOf (mapv :id episodes) (:id ep))
        earlier (into #{} (mapcat :palette (take (max 0 i) episodes)))]
    (vec (sort (remove earlier (:palette ep))))))

