(ns assertive-app.je-derive
  "Live journal-entry derivation from selected assertions — the firm
   rulebook made executable.

   Dual-fluency principle (platform design notes): students see which
   assertions are load-bearing for which line of the journal entry.
   Each rule maps an assertion pattern (possibly context-dependent) to
   one JE line, with plain-language rule text — so every derived line
   can answer 'which rule produced you?', and every selected assertion
   that produces no line is surfaced as RECORDED BUT NOT REFLECTED:
   the recording-vs-reporting distinction as a UI element.

   The derivation is faithful, not corrective: wrong assertions produce
   wrong (or partial) journal entries without comment. Partial entries
   render missing sides as prompts, not errors."
  (:require [clojure.string :as str]
            [assertive-app.calc :as calc]
            [assertive-engine.model.quantity :as q]
            [assertive-app.cost-basis :as cost]
            [assertive-app.chain :as chain]))

;; ---------------------------------------------------------------------------
;; Helpers
;; ---------------------------------------------------------------------------

(defn- parse-num [s]
  (try (Double/parseDouble (str/trim s)) (catch Exception _ nil)))

(defn- num-or-nil [v]
  (cond
    (number? v) v
    (string? v) (parse-num v)
    :else nil))

(defn- item-phrase
  "An item id as it reads inside a sentence: printed-tshirts becomes
   \"printed t-shirts\". Labels are a translation, never data, so this
   falls back to the id with its hyphens opened out rather than failing
   on an item it has not been told about."
  [item]
  (if-let [v (chain/variety-of item)]
    (str (item-phrase (chain/base-item item)) " (" (chain/variety-name v) ")")
  (let [id (some-> item name)]
    (case id
      "blank-tshirts"   "blank t-shirts"
      "printed-tshirts" "printed t-shirts"
      "ink-cartridges"  "ink cartridges"
      "t-shirt-printer" "t-shirt printers"
      "logo-design"     "logo designs"
      (some-> id (str/replace "-" " "))))))

(defn as-flows
  "A flow assertion's value as a sequence.

   A transformation consumes more than one thing: printing a shirt takes
   a blank shirt AND ink. The research model writes `consumes` as a list
   for exactly this reason, and a single map is just the one-element
   case. Normalizing here means every rule downstream fires once per
   thing consumed rather than once per assertion, which is what makes a
   multi-input production entry come out with a credit per input."
  [v]
  (cond (nil? v) []
        (sequential? v) (vec v)
        (map? v) [v]
        :else []))

(defn- params-match?
  "Do the selected params for an assertion satisfy the rule's param
   pattern? Pattern values may be a string (equality) or a set (any-of)."
  [selected-params pattern]
  (every? (fn [[k v]]
            (let [actual (get selected-params k)]
              (if (set? v) (contains? v actual) (= actual v))))
          pattern))

(defn- assertion-matches?
  "Is the rule's :when (or a context condition) satisfied by the
   student's selections? Returns the matched assertion code or nil."
  [selections {:keys [assertion params]}]
  (when-let [sel (get selections assertion)]
    (when (params-match? sel (or params {}))
      assertion)))

(defn- context-satisfied?
  "Check a rule's :context {:all-of [...] :none-of [...]} conditions.
   Returns {:ok? bool :used [codes]} -- used codes become provenance."
  [selections {:keys [all-of none-of]}]
  (let [matched (mapv #(assertion-matches? selections %) (or all-of []))
        blocked (some #(assertion-matches? selections %) (or none-of []))]
    {:ok?  (and (every? some? matched) (nil? blocked))
     :used (vec (remove nil? matched))}))

;; ---------------------------------------------------------------------------
;; The firm rulebook
;;
;; Account names match classification.clj's vocabulary exactly.
;; :amount is one of
;;   :flow      -- the matched assertion's own :quantity parameter
;;   :monetary  -- the quantity on whichever selected assertion carries
;;                 monetary units (receives/provides/requires)
;;   :unknown   -- no amount derivable from assertions (renders as ?)
;; ---------------------------------------------------------------------------

(def rulebook
  [;; -------- Money flows --------
   {:id :cash-in
    :when {:assertion :receives :params {:unit "monetary-unit"}}
    :line {:side :debit :account "Cash"}
    :amount :flow
    :text "Money the business holds is Cash — an asset, because it can be turned to any future use the business has. More came in."}

   {:id :cash-out
    :when {:assertion :provides :params {:unit "monetary-unit"}}
    :line {:side :credit :account "Cash"}
    :amount :flow
    :text "Money the business holds is Cash — an asset. Some went out."}

   ;; -------- Money in for ownership: an exchange like any other -------
   ;; Common Stock is what the business gave for the money -- a share of
   ;; ownership -- so the student has to say so: `provides` ownership
   ;; units. It used to be the residual of money in with a counterparty
   ;; and nothing else said, which put Common Stock on the first
   ;; assertion of every cash sale; Matt, 2026-10-06: "Common stock is
   ;; still an exchange, just for ownership interest." Money in with
   ;; nothing given now stays unbalanced, and the placeholder asks what
   ;; the business gave up.
   {:id :owner-capital
    :when {:assertion :receives :params {:unit "monetary-unit"}}
    :context {:all-of  [{:assertion :has-counterparty}
                        {:assertion :provides :params {:unit #{"ownership-units" "ownership-unit"}}}]
              :none-of [{:assertion :provides :params {:unit "physical-unit"}}
                        {:assertion :requires}
                        {:assertion :modifies}
                        {:assertion :fulfills}
                        {:assertion :consumes}]}
    ;; Common Stock for every owner, proprietor or shareholder: 2101 uses
    ;; the corporation's word, and at this stage the two are one position
    ;; (decided 2026-10-05). Nothing in the assertions tells them apart.
    :line {:side :credit :account "Common Stock"}
    :amount :monetary
    :text "Money came in, and what the business gave for it was a share of itself: ownership units. That is still an exchange — cash for an ownership interest — and the interest it gave is a claim by the one who put the money in against whatever the business has. That claim is equity, and the money paid for it is Common Stock. It is not owed back: the business took on no obligation to repay, so it is not a liability."}

;; -------- Money out for ownership: the owner's draw -------------
   ;; The mirror of :owner-capital, and an exchange like it: the business
   ;; pays cash and receives back ownership units -- part of the owner's
   ;; claim on it. It used to be the residual of money out to a named
   ;; party with nothing else said, which put Owner's Drawing on the first
   ;; assertion of every cash purchase (Matt, 2026-10-06). A temporary
   ;; account, closed to capital at year end, as Dividends is closed to
   ;; Retained Earnings.
   {:id :owner-drawing
    :when {:assertion :provides :params {:unit "monetary-unit"}}
    :context {:all-of  [{:assertion :has-counterparty}
                        {:assertion :receives :params {:unit #{"ownership-units" "ownership-unit"}}}]
              :none-of [{:assertion :requires}
                        {:assertion :fulfills}
                        {:assertion :modifies}
                        {:assertion :reports}
                        {:assertion :consumes}
                        {:assertion :is-required-by}
                        {:assertion :is-allowed-by}
                        {:assertion :is-protected-by}]}
    :line {:side :debit :account "Owner's Drawing"}
    :amount :flow
    :text "Money went out, and what came back for it was ownership units: part of the owner's claim on the business. That is still an exchange — cash for an ownership interest, the reverse of an investment — and the owner's claim is smaller by what they took. Owner's Drawing records it for the period and is closed to capital at year end. It is not an expense: nothing was used up earning revenue."}

   ;; -------- Keeping an earlier promise --------------------------------
   ;; `fulfills` names the promise, and the record says what it was: which
   ;; account it has sat in since it was made. Paying clears a debt;
   ;; collecting clears a claim. A promise the student does not name, or
   ;; one the record does not hold open, has no account to clear -- said
   ;; as such rather than guessed from the amount or the counterparty.
   {:id :settle-debt
    :when {:assertion :provides :params {:unit "monetary-unit"}}
    ;; A promise kept, not an expectation: a sale that keeps the
    ;; expectation its batch was bought under settles nothing.
    :context {:all-of [{:assertion :fulfills :params {:action "requires"}}]}
    :line {:side :debit :account :settled-debt}
    :amount :flow
    :text "Money went out to keep a promise the business made earlier. The debt that promise put on the books is cleared by it, so the account it has sat in since is debited: nothing new is owed, and less of the old is."}

   {:id :settle-claim
    :when {:assertion :receives :params {:unit "monetary-unit"}}
    :context {:all-of [{:assertion :fulfills :params {:action "requires"}}]}
    :line {:side :credit :account :settled-claim}
    :amount :flow
    :text "Money came in because somebody kept a promise made to the business earlier. The claim that promise put on the books is cleared by it, so the account it has sat in since is credited: nothing was earned today, and less is owed."}

   ;; -------- A distribution declared ------------------------------------
   ;; Nothing moves on the day. The board's declaration is the promise, so
   ;; its amount is the amount; `reports` says what kind of recognition
   ;; this is. 2101 debits a temporary Dividends account, closed to
   ;; Retained Earnings at year end, beside Revenues and Expenses.
   {:id :dividends-declared
    :when {:assertion :reports :params {:category "distribution"}}
    :context {:all-of [{:assertion :requires :params {:action "provides" :unit "monetary-unit"}}]}
    :line {:side :debit :account "Dividends"}
    :amount :monetary
    :text "A distribution to the owners has been declared. It is not an expense — nothing was consumed earning revenue — but a return of what the business earned to the people who own it. Dividends records it for the period and is closed to Retained Earnings at year end."}
   {:id :dividends-payable
    :when {:assertion :reports :params {:category "distribution"}}
    :context {:all-of [{:assertion :requires :params {:action "provides" :unit "monetary-unit"}}]}
    :line {:side :credit :account "Dividends Payable"}
    :amount :monetary
    :text "Declaring it is the promise: from today the business owes the owners that money, and it is a liability until it is paid. The `requires` says so."}

   ;; -------- Goods received: the account is the item's POSITION -------
   ;; Not three rules keyed on which item it is. One rule that asks where
   ;; the thing sits in the chain of what SP has recorded: an input, a
   ;; thing between stages, a thing ready to sell, capital held for use.
   ;; Raw materials and work in process are readings of the record, so
   ;; they are resolved here rather than asserted by the student.
   {:id :goods-in
    :when {:assertion :receives :params {:unit "physical-unit"}}
    :line {:side :debit :account :position}
    :amount :monetary
    :text :position}

   ;; The same rule for a thing with no physical substance. A separate
   ;; rule rather than a relaxed one, because the denomination is the
   ;; assertion doing the work and it should be visible in the rulebook
   ;; that this is a different thing being said.
   {:id :intangible-in
    :when {:assertion :receives :params {:unit "intellectual-property"}}
    :line {:side :debit :account :position}
    :amount :monetary
    :text :position}

   ;; -------- Adjusting entries: a calculation recorded as an event ------
   ;; `reports` carries a category, a basis, and the amount the
   ;; calculation builder produced. Each basis is a different reason to
   ;; recognize something the exchanges did not: use of a long-lived
   ;; asset, doubt about a receivable, a cost incurred before it is paid,
   ;; a prepaid used up, an advance earned.
   {:id :depreciation
    :when {:assertion :reports :params {:category "expense" :basis "systematic-allocation"}}
    :denomination :physical
    :line {:side :debit :account "Depreciation Expense"}
    :amount :reported
    :text "A long-lived asset is used up a little each period. The part used this period is an expense; the calculation is the assertion, and the record keeps how it was worked out."}
   {:id :depreciation-contra
    :when {:assertion :reports :params {:category "expense" :basis "systematic-allocation"}}
    :denomination :physical
    :line {:side :credit :account "Accumulated Depreciation"}
    :amount :reported
    :text "The asset is not written down directly: what has been used up so far accumulates beside it, so the original cost stays visible."}

   ;; The same calculation, spread the same way, over a thing with no
   ;; physical substance. 2101: intangibles are amortized "in the same
   ;; way that plant assets are depreciated" -- so the arithmetic is
   ;; identical and only the denomination of the asset differs. Nothing
   ;; here is looked up; the record said what kind of thing it was when
   ;; it was acquired.
   {:id :amortization
    :when {:assertion :reports :params {:category "expense" :basis "systematic-allocation"}}
    :denomination :intangible
    :line {:side :debit :account "Amortization Expense"}
    :amount :reported
    :text "An intangible is used up over its life just as a machine is, and the part used this period is an expense. It is called amortization rather than depreciation only because the thing has no physical substance -- which is what you said when you recorded acquiring it."}
   {:id :amortization-contra
    :when {:assertion :reports :params {:category "expense" :basis "systematic-allocation"}}
    :denomination :intangible
    :line {:side :credit :account "Accumulated Amortization"}
    :amount :reported
    :text "What has been used up so far accumulates beside the asset, so its original cost stays visible -- the same treatment a machine gets."}
   {:id :bad-debt
    :when {:assertion :reports :params {:category "expense" :basis #{"estimation" "aging" "percent-of-sales"}}}
    :line {:side :debit :account "Bad Debt Expense"}
    :amount :reported
    :text "Some of what customers owe will not arrive. The probabilities recorded on those sales (expects) say how much; that shortfall is a cost of having sold on credit."}
   {:id :bad-debt-allowance
    :when {:assertion :reports :params {:category "expense" :basis #{"estimation" "aging" "percent-of-sales"}}}
    :line {:side :credit :account "Allowance for Doubtful Accounts"}
    :amount :reported
    :text "The receivable is not reduced directly — no particular customer has failed yet. The doubt sits beside it as an allowance."}
   ;; An accrual's promise names who is owed, and that is what names the
   ;; lines: employees are owed wages, a lender is owed interest. A
   ;; promise to nobody in particular still accrues, generically.
   {:id :accrued-wages-expense
    :when {:assertion :reports :params {:category "expense" :basis "accrual"}}
    :context {:all-of [{:assertion :requires :params {:action "provides" :unit "monetary-unit" :party "employees"}}]}
    :line {:side :debit :account "Wages Expense"}
    :amount :reported
    :text "Work has been done for the business before any money moved, and the promise says who is owed for it: employees. The expense belongs to the period the work was done."}
   {:id :accrued-wages-payable
    :when {:assertion :reports :params {:category "expense" :basis "accrual"}}
    :context {:all-of [{:assertion :requires :params {:action "provides" :unit "monetary-unit" :party "employees"}}]}
    :line {:side :credit :account "Wages Payable"}
    :amount :reported
    :text "And what is owed to them is a claim on the business until payday: the `requires` says so, and who it is to."}
   {:id :accrued-interest-expense
    :when {:assertion :reports :params {:category "expense" :basis "accrual"}}
    :context {:all-of [{:assertion :requires :params {:action "provides" :unit "monetary-unit" :party "lender"}}]}
    :line {:side :debit :account "Interest Expense"}
    :amount :reported
    :text "Interest has run up on borrowed money before any was paid, and the promise says who is owed it: the lender. The expense belongs to the period the money was borrowed for."}
   {:id :accrued-interest-payable
    :when {:assertion :reports :params {:category "expense" :basis "accrual"}}
    :context {:all-of [{:assertion :requires :params {:action "provides" :unit "monetary-unit" :party "lender"}}]}
    :line {:side :credit :account "Interest Payable"}
    :amount :reported
    :text "And what is owed to the lender is a claim on the business until it is paid: the `requires` says so, and who it is to."}
   {:id :accrued-expense
    :when {:assertion :reports :params {:category "expense" :basis "accrual"}}
    :context {:all-of  [{:assertion :requires :params {:action "provides" :unit "monetary-unit"}}]
              :none-of [{:assertion :requires :params {:party "employees"}}
                        {:assertion :requires :params {:party "lender"}}]}
    :line {:side :debit :account "Accrued Expense"}
    :amount :reported
    :text "A cost has been incurred before any money moved. The expense belongs to the period it was incurred. Say whom the promise is to — employees, a lender — and the record can name it."}
   {:id :accrued-liability
    :when {:assertion :reports :params {:category "expense" :basis "accrual"}}
    :context {:all-of  [{:assertion :requires :params {:action "provides" :unit "monetary-unit"}}]
              :none-of [{:assertion :requires :params {:party "employees"}}
                        {:assertion :requires :params {:party "lender"}}]}
    :line {:side :credit :account "Accrued Liabilities"}
    :amount :reported
    :text "And what is owed for it is a claim on the business until it is paid: the `requires` says so."}
   {:id :prepaid-used
    :when {:assertion :reports :params {:category "expense" :basis "time-based"}}
    ;; Named for what was actually prepaid, which the record says.
    :line {:side :debit :account :prepaid-service}
    :amount :reported
    :text "Part of what was paid for in advance has now been used — time has passed. That part is an expense of this period."}
   {:id :prepaid-down
    :when {:assertion :reports :params {:category "expense" :basis "time-based"}}
    :line {:side :credit :account "Prepaid Expense"}
    :amount :reported
    :text "The right to future service is smaller by the same amount."}
   {:id :advance-earned
    :when {:assertion :reports :params {:category "revenue" :basis "earned"}}
    ;; The account the advance was credited to when it came in -- one
    ;; liability, cleared as it is earned. It debited "Unearned Revenue",
    ;; a second account, so the books carried the advance in one and its
    ;; earning in another.
    :line {:side :debit :account "Unearned Revenue"}
    :amount :reported
    :text "Part of an advance has been earned: the goods or service it paid for have now been provided. The business owes that much less."}
   {:id :advance-revenue
    :when {:assertion :reports :params {:category "revenue" :basis "earned"}}
    :line {:side :credit :account "Revenue"}
    :amount :reported
    :text "And that part is revenue now — earned by providing, not by being paid."}

   ;; -------- Paid ahead: a right to something still to come -----------
   ;; The PROMISE makes the asset, not the probability. This fired on
   ;; `expects` and so told a student the asset came from their
   ;; confidence figure -- on the same screen as the note saying `expects`
   ;; never adds a line, and while `requires` was told it had added
   ;; nothing. A receivable derives from the customer's promise; a
   ;; prepaid derives from the vendor's, and the two are the same rule
   ;; read in the two directions.
   {:id :prepaid
    :when {:assertion :requires
           :params {:action "receives" :unit #{"service-unit" "physical-unit"}}}
    :context {:all-of [{:assertion :provides :params {:unit "monetary-unit"}}]
              :none-of [{:assertion :receives}]}
    :line {:side :debit :account "Prepaid Expense"}
    :amount :monetary
    :text "The business paid, and the vendor is now bound to deliver. Nothing has been used up yet; what the business holds is that promise — a right to something still to come, kept for a future use. That is an asset, Prepaid Expense, until the service is received and used. How likely the vendor is to keep the promise is recorded beside it, in `expects`, and changes nothing here."}

   ;; -------- Money paid because a rule said so ------------------------
   ;; Nothing comes back. A tax or a license fee buys no asset and no
   ;; service the business could resell or carry; what it buys is the
   ;; right to keep operating this period, which is gone when the period
   ;; is. So it is an expense, and the rule that compelled it is what
   ;; names the expense.
   {:id :tax-expense
    :when {:assertion :is-required-by
           :params {:framework #{"tax-code" "sec-regulations"}}}
    :context {:all-of [{:assertion :provides :params {:unit "monetary-unit"}}]
              :none-of [{:assertion :receives}]}
    :line {:side :debit :account "Income Tax Expense"}
    :amount :monetary
    :text "The business paid because the tax code required it, and nothing came back that it could keep. `is-required-by` is what makes this an expense rather than a purchase: money went out under a rule, not in exchange for a thing."}

   {:id :compliance-expense
    :when {:assertion :is-required-by
           :params {:framework #{"industry-regs" "environmental-regs"}}}
    :context {:all-of [{:assertion :provides :params {:unit "monetary-unit"}}]
              :none-of [{:assertion :receives}]}
    :line {:side :debit :account "Licenses Expense"}
    :amount :monetary
    :text "A license or a certification the regulator demands. The business is no richer for it — it is allowed to carry on, this period, which is not a thing it holds."}

   {:id :organization-costs
    :when {:assertion :is-allowed-by
           :params {:framework "state-business-law"}}
    :context {:all-of [{:assertion :provides :params {:unit "monetary-unit"}}]
              :none-of [{:assertion :receives}]}
    :line {:side :debit :account "Organization Costs"}
    :amount :monetary
    :text "What it cost to bring the business into existence under state law. Unlike a tax, this one buys something that lasts — the entity itself — so it is carried rather than expensed at once."}

   ;; -------- A service received --------------------------------------
   {:id :service-expense
    :when {:assertion :receives
           :params {:unit "service-unit"}}
    :line {:side :debit :account "Services Expense"}
    :amount :monetary
    :text "The business received a service — work done for it, used up as it was done. Nothing is left to keep for a future use, so there is no asset to carry forward: it is a cost of the period. What the business paid or owes for it is the money side of the same exchange."}

   ;; -------- Labor received ------------------------------------------
   {:id :wage-expense
    :when {:assertion :receives
           :params {:unit #{"effort" "effort-unit"}}}
    :line {:side :debit :account "Wage Expense"}
    :amount :monetary
    :text "The business received effort — someone's labor. Labor is consumed as it is given: there is no asset to carry forward, so it is an expense in the period. What the business owes or paid for it is the money side of the same exchange."}

   ;; -------- Goods provided: revenue needs a counterparty ------------
   ;; Revenue is providing FINISHED GOODS to a counterparty -- goods the
   ;; record says were made or bought to be sold as they stand. Which
   ;; item that is depends on the business: printed shirts for a printer,
   ;; blank ones for a shop that sells blanks on. The rule asks the
   ;; position, not the item.
   {:id :revenue
    :when {:assertion :provides
           :params {:unit "physical-unit"}}
    :position :finished-goods
    :context {:all-of [{:assertion :has-counterparty}]}
    :line {:side :credit :account "Sales Revenue"}
    :amount :monetary
    :entry-label "Revenue Recognition"
    :text "the rulebook: providing finished goods to a counterparty is a sale. Revenue is credited for what the counterparty gives in return — or, on credit, for what they are bound to give: the `requires` is what fixes the amount, and what makes goods going out a sale rather than a gift. How likely they are to pay does not change it. Notice: 'Revenue' is a label applied to this PATTERN of assertions, not a fact the business observed."}

   {:id :cogs
    :when {:assertion :provides
           :params {:unit "physical-unit"}}
    :position :finished-goods
    :context {:all-of [{:assertion :has-counterparty}]}
    :line {:side :debit :account "Cost of Goods Sold"}
    :amount :cost-basis
    :entry-label "Cost Recognition"
    :text "The shirts the business gave up had a cost. That cost leaves inventory and becomes an expense — at cost, which the assertions about THIS exchange do not carry. (It lives in the production events.)"}

   {:id :cogs-inventory
    :when {:assertion :provides
           :params {:unit "physical-unit"}}
    :position :finished-goods
    :context {:all-of [{:assertion :has-counterparty}]}
    ;; Finished Goods or Merchandise Inventory, by where the goods came from.
    :line {:side :credit :account :position}
    :amount :cost-basis
    :entry-label "Cost Recognition"
    :text "The finished goods asset decreases by the same cost."}

   ;; -------- Obligations: SAME assertion, different account,
   ;;          depending on which way the goods flowed ---------------
   {:id :receivable
    ;; The business is to RECEIVE money: provides and receives are always
    ;; the business's own actions, so a customer's promise is recorded as
    ;; what the business will receive, not as the customer providing.
    :when {:assertion :requires
           :params {:action "receives" :unit "monetary-unit"}}
    :context {:all-of [{:assertion :provides :params {:unit "physical-unit"}}]}
    :line {:side :debit :account "Accounts Receivable"}
    :amount :flow
    :text "The business provided goods and someone is now required to provide money: a right to collect. the rulebook calls that Accounts Receivable — an asset. The SAME 'requires' assertion becomes a liability when the goods flow the other way."}

   {:id :payable
    :when {:assertion :requires
           :params {:action "provides" :unit "monetary-unit"}}
    :context {:all-of [{:assertion :receives :params {:unit "physical-unit"}}]
              :none-of [{:assertion :provides :params {:unit "physical-unit"}}]}
    :line {:side :credit :account "Accounts Payable"}
    :amount :flow
    :text "The business received goods and is required to provide money later: an obligation. the rulebook calls that Accounts Payable — a liability. The SAME 'requires' assertion becomes an asset when the goods flow the other way."}

   ;; -------- Money for money: a loan --------------------------------
   ;; Not a trade payable: the `:payable` rule above asks for goods to
   ;; have come in, and nothing did. What came in was cash, against a
   ;; promise to give cash back, and that is what a note payable is.
   ;;
   ;; Found by the balance oracle, not by reading: a practice record's
   ;; books were out by exactly the loan principal, every time, because
   ;; the borrowing derived its Cash debit and no credit at all.
   {:id :notes-payable
    :when {:assertion :requires
           :params {:action "provides" :unit "monetary-unit"}}
    :context {:all-of  [{:assertion :receives :params {:unit "monetary-unit"}}]
              :none-of [{:assertion :receives :params {:unit "physical-unit"}}
                        {:assertion :provides :params {:unit "physical-unit"}}]}
    :line {:side :credit :account "Notes Payable"}
    :amount :flow
    :text "The business took cash and promised cash back. Nothing was bought and nothing was sold — the promise IS the transaction — so the credit is not Accounts Payable, which is what you owe a supplier for goods, but Notes Payable: borrowed money, owed as money."}

   ;; The mirror. `:receivable` above asks for goods to have gone out;
   ;; here what went out was cash, so it does not fire and this does --
   ;; the two cannot both match. The asset comes from `requires`, as it
   ;; does everywhere: the borrower is bound exactly as a credit
   ;; customer is. `expects` sits beside it on the classification and
   ;; adds no line, which is the whole of the settled asymmetry.
   {:id :notes-receivable
    :when {:assertion :requires
           :params {:action "receives" :unit "monetary-unit"}}
    :context {:all-of  [{:assertion :provides :params {:unit "monetary-unit"}}]
              :none-of [{:assertion :provides :params {:unit "physical-unit"}}
                        {:assertion :receives :params {:unit "physical-unit"}}]}
    :line {:side :debit :account "Notes Receivable"}
    :amount :flow
    :text "The business handed over cash against a promise of cash back. Nothing was sold, so the debit is not Accounts Receivable — what a customer owes for goods — but Notes Receivable: money lent, owed back as money."}

   ;; -------- Interest earned before it is collected ------------------
   ;; The mirror of the expense accrual, promise and all: the `requires`
   ;; says who is to pay the business -- the borrower -- and that names
   ;; the receivable (symmetry decided 2026-10-05; until then revenue
   ;; accrued with no promise while expense needed one).
   {:id :interest-receivable
    :when {:assertion :reports :params {:category "revenue" :basis "accrual"}}
    :context {:all-of [{:assertion :requires :params {:action "receives" :unit "monetary-unit" :party "borrower"}}]}
    :line {:side :debit :account "Interest Receivable"}
    :amount :reported
    :text "Interest has been earned by the mere passing of time on money already lent, and the promise says who owes it: the borrower. It is the business's whether or not anyone has paid it yet, so it is an asset now."}
   {:id :interest-revenue
    :when {:assertion :reports :params {:category "revenue" :basis "accrual"}}
    :context {:all-of [{:assertion :requires :params {:action "receives" :unit "monetary-unit" :party "borrower"}}]}
    :line {:side :credit :account "Interest Revenue"}
    :amount :reported
    :text "And it is revenue of THIS period, not of the period the cash arrives in. No exchange marks the moment, which is why `reports` has to state the amount and the basis it was worked out on."}
   {:id :accrued-receivable
    :when {:assertion :reports :params {:category "revenue" :basis "accrual"}}
    :context {:all-of  [{:assertion :requires :params {:action "receives" :unit "monetary-unit"}}]
              :none-of [{:assertion :requires :params {:party "borrower"}}]}
    :line {:side :debit :account "Accrued Receivable"}
    :amount :reported
    :text "Something has been earned before any money moved, and someone is to pay for it. Say who the promise is from — a borrower — and the record can name what is owed."}
   {:id :accrued-revenue
    :when {:assertion :reports :params {:category "revenue" :basis "accrual"}}
    :context {:all-of  [{:assertion :requires :params {:action "receives" :unit "monetary-unit"}}]
              :none-of [{:assertion :requires :params {:party "borrower"}}]}
    :line {:side :credit :account "Accrued Revenue"}
    :amount :reported
    :text "And it is revenue of the period it was earned in, not the period the cash arrives."}

   ;; -------- Cash in advance of goods --------------------------------
   {:id :deferred-revenue
    :when {:assertion :requires
           :params {:action "provides" :unit "physical-unit"}}
    :context {:all-of [{:assertion :receives :params {:unit "monetary-unit"}}]}
    :line {:side :credit :account "Unearned Revenue"}
    :amount :monetary
    :text "The business took the money first and still owes the goods. Until the goods are provided, the cash is a liability — Unearned Revenue — not earned revenue."}

   ;; -------- Production -----------------------------------------------
   {:id :production-out
    :when {:assertion :consumes :params {:unit "physical-unit"}}
    :line {:side :credit :account :position}
    :amount :input-cost
    :text "Production used up raw materials; the asset decreases at cost."}

   {:id :production-in
    :when {:assertion :creates :params {:unit "physical-unit"}}
    :line {:side :debit :account :position}
    :amount :total-input-cost
    :text "Production created finished goods; the asset increases at the cost of what went in."}])

;; ---------------------------------------------------------------------------
;; Recorded-but-not-reflected explanations
;; ---------------------------------------------------------------------------

(def position-texts
  "Why the item landed in this account. The position is read off the
   chain (and SP's catalog of what kind of thing each item is), so the
   explanation names the reasoning rather than the item."
  ;; Each says what the thing IS to the business and why -- its future
  ;; use -- which is what the account name stands for. Why an asset sits
  ;; on the debit side is the accounting equation's business, not ours.
  {:raw-materials      "Having these allows consuming them to make something — a stock, and each later event that consumes them draws on it. A thing that allows future events is an asset, and one that allows its own consumption in production is Raw Materials Inventory."
   :work-in-process    "This item was created by one transformation and consumed by another: it is caught between stages. Nobody asserted that — it is true because of what the record shows happened next, and it would stop being true if nothing further consumed it."
   :finished-goods     "Having these allows providing them as they stand — a stock, and each sale draws on it. A thing that allows its own sale is inventory held for sale."
   :capital            "This allows events that consume and create other things, and is not itself consumed by them. A thing that allows future events and is still there after them is a long-lived asset: Equipment when it is a machine, an intangible asset when it is a design."
   :service            "A service consumed rather than a thing held: it is a cost of the period, not an asset."})

(def not-reflected-texts
  "Why an assertion produces no line.

   These are not shortcomings. Double-entry records completed exchanges
   measured in money, and that convention -- the monetary unit
   assumption, chiefly -- is what makes entries comparable, addable and
   auditable in the first place. The cost of it is that anything without
   a money measure has nowhere to go, which is normally handled by
   writing it down somewhere else, or not at all.

   Keeping those assertions is the point: the entry stays exactly as
   double-entry intends, and the rest of what SP knows stays with it."
  ;; Measurement, not recognition. ACCT 2101 recognizes the receivable at
  ;; the sale in every case and uses the allowance to report it at what is
  ;; expected to be collected; the word "probable" does not appear in the
  ;; course at all, and FASB removed it from the definition of an asset in
  ;; 2021. So nothing here gates on a confidence figure being high enough.
  {:expects "A probability is not a money amount, so nothing is posted here. `requires` does the work in this entry — the promise is what makes the goods going out a sale, fixes the amount, and puts the claim on the books. What this number does is later, and in one place: at period end the allowance for doubtful accounts is estimated from these confidences, and the charge for it is Bad Debt Expense, matched against the sales that produced the debts. It is also what lets you compare later what you expected with what occurred."
   :is-allowed-by "The authority for an event is not itself an exchange, so no account carries it. Keeping it is what lets an entry be traced back to the rule that permitted it."
   :allows "`allows` records a capacity: what the thing acquired lets the business do later — turn blank shirts and ink into printed shirts, say. A capacity is not an amount of money, so it is not a line of its own. It still does two jobs. When the business pays for something, saying what it allows is what makes it an asset held for use: a printer that allows printing is Equipment, not stock to resell. And when a later event uses the capacity, it points back here with `is-allowed-by`."
   :is-required-by "A rule that compels a payment does reach the entry: money out under a rule buys nothing the business can hold, so it is an expense, and the rule is what names it. Nothing was paid under this one, so no account carries it."
   :requires "A promise is recorded here. It reaches the entry as a claim in money — something owed, or owing — when the pattern says so; this one does not add a line of its own."
   :fulfills "The promise this event keeps is named here, and the entry reads it: the account that promise has sat in since it was made is the one cleared or drawn down. Naming it adds no line of its own — it says which line the others are about."
   :reports "Reporting assertions drive calculations rather than journal-entry lines."
   ;; Only a creation with no rule reaches here: printed shirts made by
   ;; production have their line. What is left is a thing made in-house
   ;; that GAAP will not carry -- a design, above all.
   :creates "The design exists, and the record says the business made it and owns it. GAAP does not put an internally created design on the balance sheet: what it cost to make is an expense as it is incurred — here, the designer's wages. Bought from someone else, the same design would be an asset, Design (Intangible Asset). The record keeps what double-entry leaves out."})

(def context-roles
  {:has-date "stamps the entry's date"
   :has-counterparty "names the other party — whose claim, whose debt, who was paid — without appearing on any line. It never decides what a thing IS; the chain does that"})

;; ---------------------------------------------------------------------------
;; Amount resolution
;; ---------------------------------------------------------------------------

(defn params->quantity
  "AALP's flat assertion params -> an assertive-engine quantity.

   The engine's quantity, {:value N :unit {:unit-type K :unit U}}, is the
   substrate. Denomination travels WITH the value, so nothing downstream
   can mistake seven t-shirts for seven dollars: they are no longer both
   just the number 7. This is the translation seam -- assertions in,
   engine quantities out; account labels come later and only for display."
  [{:keys [unit physical-item quantity]}]
  (when-let [v (num-or-nil quantity)]
    (case (some-> unit name)
      "monetary-unit"      (q/monetary v)
      "physical-unit"      (q/physical v (keyword (or physical-item "unspecified")))
      ("time-unit" "time") (q/time-qty v)
      ("effort-unit" "effort") (q/effort v)
      ;; A service is work done for the business: effort it received.
      "service-unit"           (q/effort v)
      ;; A claim on the business: countable, additive, commensurable
      ;; between holders -- and deliberately NOT monetary, so it can
      ;; never price a journal-entry line. Units are recorded; what they
      ;; are worth is a different question with a different answer.
      ("ownership-units" "ownership-unit") (q/quantity v :claim :ownership-unit)
      ;; A right, not a thing: countable and held, with no physical
      ;; substance. Its own denomination, because that absence is the
      ;; whole of what separates an intangible from equipment -- and
      ;; because a design must never be addable to a pile of shirts.
      "intellectual-property" (q/quantity v :intangible :intellectual-property)
      nil)))

(defn monetary-quantity?
  "Is this engine quantity denominated in money? A journal-entry line is
   measured in currency, so only such a quantity may price one."
  [qty]
  (= :monetary (get-in qty [:unit :unit-type])))

(defn monetary?
  "Is this assertion's selection denominated in money?"
  [params]
  (monetary-quantity? (params->quantity params)))

(defn- monetary-amount
  "The monetary quantity among the student's selections, else the
   problem's :amount variable lifted into one.

   Order matters only when several flows are monetary; it follows the
   money the entry is measured by -- cash that actually moved
   (receives / provides) before an amount merely owed or expected."
  [selections variables]
  (or (some (fn [code]
              (let [qty (params->quantity (get selections code))]
                (when (monetary-quantity? qty) qty)))
            [:receives :provides :requires :expects])
      (when-let [v (num-or-nil (:amount variables))] (q/monetary v))))

(defn- monetary-source
  "Which of the student's assertions the entry's money amount was taken
   from — the same search `monetary-amount` makes, reporting the code
   rather than the figure.

   A line measured by money somebody else's assertion carries should say
   so. On a credit sale the revenue is $625 because the customer is bound
   to pay $625: `requires` is what fixes the amount, and what makes the
   goods going out a sale rather than a gift. The line used to credit
   Revenue and name only `provides` and `has-counterparty`, leaving the
   figure with no visible source."
  [selections]
  (some (fn [code]
          (when (monetary-quantity? (params->quantity (get selections code))) code))
        [:receives :provides :requires :expects]))

(defn- resolve-amount
  "Resolve one line's amount as an engine quantity.
   Returns {:quantity q|nil :unresolved? bool}.

   :flow uses the matched assertion's own quantity, but only when that
   quantity is itself monetary -- otherwise it falls back to the
   transaction's monetary amount rather than spending a physical count.
   :unknown means the assertions genuinely do not carry this figure
   (a cost that lives in other events); it stays nil and is marked
   unresolved so nothing downstream invents a number for it."
  ([amount-kind matched-code matched-params selections variables]
   (resolve-amount amount-kind matched-code matched-params selections variables nil))
  ([amount-kind matched-code matched-params selections variables context]
   (let [basis (:cost-basis context)
         priced (fn [item units reason]
                  (if-let [c (cost/cost-of basis item units (:from-event matched-params))]
                    {:quantity (q/monetary c) :unresolved? false}
                    {:quantity nil :unresolved? true :unresolved-reason reason}))]
     (case amount-kind
       :flow     (let [own (params->quantity matched-params)]
                   {:quantity (if (monetary-quantity? own)
                                own
                                (monetary-amount selections variables))
                    :unresolved? false})
       :monetary {:quantity (monetary-amount selections variables) :unresolved? false}
       ;; The figure the calculation builder produced, carried on the
       ;; reports assertion itself.
       :reported (if-let [n (num-or-nil (:amount matched-params))]
                   {:quantity (q/monetary n) :unresolved? false}
                   {:quantity nil :unresolved? true
                    :unresolved-reason "The calculation has not been done yet: the reports assertion carries no amount."})

       ;; What the goods COST -- not what they sold for. Recovered from
       ;; the events that acquired or produced them (see cost-basis).
       ;;
       ;; The matching is the student's to make. Recognizing revenue is
       ;; what raises the question of which goods went out to earn it,
       ;; and only the record can answer it -- so where the chain holds
       ;; lots to choose between, the cost stays unpriced until one is
       ;; named. Pricing it silently by weighted average would perform
       ;; the matching on the student's behalf and teach that it is not
       ;; a decision. Where the record holds nothing, the honest answer
       ;; is still that there is no cost to find.
       :cost-basis (let [p    matched-params
                         item (chain/flow-item p)
                         ;; Every lot the business holds, not only lots of
                         ;; the item sold: naming the wrong one is a thing a
                         ;; student can do, and the record has to be able to
                         ;; say so rather than quietly matching on item first.
                         ;; The lots as they stood BEFORE this event.
                         ;;
                         ;; The event being priced is itself an outflow, and
                         ;; whether it is already in `:events` depends on
                         ;; where the derivation was called from: a drill
                         ;; problem is not in its company's record, while a
                         ;; recorded sale is in the student's ledger. So
                         ;; `:left` meant two different things, and the
                         ;; check that added this event's own draw back was
                         ;; right in one case and double-counted in the
                         ;; other -- letting a lot of 20 bear a sale of 30.
                         ;; Excluding the event by its own identifier makes
                         ;; the question the same one either way: what did
                         ;; this lot have to give?
                         cur-id (some-> (get-in context [:current :has-identifier]) name)
                         evs (cond->> (:events context)
                               cur-id (remove #(= cur-id (some-> (:has-identifier %) name))))
                         lots (seq (for [it (keys (chain/on-hand evs))
                                         b  (chain/batches evs it)]
                                     (assoc b :item it)))]
                     (cond
                       (nil? lots)
                       {:quantity nil :unresolved? true
                        :unresolved-reason "These goods have no recorded cost yet — nothing in the ledger records acquiring or producing them."}

                       (nil? (:from-event p))
                       {:quantity nil :unresolved? true
                        :needs-lot? true
                        :unresolved-reason (str "Which goods went out? Revenue is recognized, so its cost has to be "
                                                "matched against it — name the batch these came from and the cost "
                                                "follows from what the record says they cost.")}

                       :else
                       ;; The lot named has to be able to bear the sale.
                       ;; Two ways it cannot, and the record knows both:
                       ;; it holds something else, or it does not hold
                       ;; enough. Pricing anyway would let a student
                       ;; cost 25 shirts out of a batch of 20 and call
                       ;; the entry finished.
                       (let [id  (name (:from-event p))
                             lot (first (filter #(= id (:id %)) lots))
                             n   (num-or-nil (:quantity p))]
                         (cond
                           (nil? lot)
                           {:quantity nil :unresolved? true
                            :needs-lot? true
                            :unresolved-reason (str id " is not a batch this business holds.")}

                           (not= (some-> (:item lot) name) (name item))
                           {:quantity nil :unresolved? true
                            :needs-lot? true
                            :unresolved-reason (str id " holds " (item-phrase (:item lot))
                                                    ", which is not what was sold. The goods that went out were "
                                                    (item-phrase item) " — find the batch those came from.")}

                           (and n (< (:left lot) n))
                           {:quantity nil :unresolved? true
                            :needs-lot? true
                            :unresolved-reason (str id " holds only " (:left lot) " of " (item-phrase item)
                                                    ", and " n " went out. A batch cannot supply more than it has"
                                                    " — check what each one has left.")}

                           :else
                           (priced item (:quantity p)
                                   "These goods have no recorded cost yet — nothing in the ledger records acquiring or producing them.")))))

       ;; A transformation is worth what went into it. For a consumed
       ;; line that is this input's own cost; for the created line it is
       ;; the total of everything consumed, since the output is worth the
       ;; sum of what made it.
       :input-cost (let [p matched-params]
                     (priced (chain/flow-item p) (:quantity p)
                             "The consumed materials have no recorded cost yet — nothing in the ledger records acquiring them."))
       :total-input-cost
       (let [inputs (as-flows (:consumes selections))
             costs  (map #(cost/cost-of basis (chain/flow-item %) (:quantity %) (:from-event %)) inputs)]
         (if (and (seq costs) (every? some? costs))
           {:quantity (q/monetary (reduce + costs)) :unresolved? false}
           {:quantity nil :unresolved? true
            :unresolved-reason "The materials consumed have no recorded cost yet — nothing in the ledger records acquiring them."}))

       :unknown  {:quantity nil :unresolved? true
                  :unresolved-reason "The assertions of this event do not carry this figure."}
       {:quantity nil :unresolved? true}))))

;; ---------------------------------------------------------------------------
;; Derivation
;; ---------------------------------------------------------------------------

(defn- resolve-position
  "The position of the item this line is about, read from the chain the
   student has recorded (including the event being booked) plus SP's
   catalog of what kind of thing each item is."
  [flow context]
  (let [item (chain/flow-item flow)
        ;; The event being booked is part of its own chain: the materials
        ;; it consumes are being consumed now, which is what makes them
        ;; inputs rather than merely things once bought.
        events (concat (:events context) [(:current context)])]
    (chain/inventory-position events item (:item-kinds context))))

(defn- established-elsewhere
  "The EARLIER events that made this item what it is.

   A student looking at the purchase of blank shirts sees only that
   shirts were received; the reason those shirts are an input was given
   when the printer was bought. Without this, the drill-down promise --
   assertions underneath, and nothing else -- holds inside an event and
   quietly fails across the chain, which is where the interesting part
   of the record lives.

   The event being booked is excluded: its assertions are already on
   display."
  [flow context]
  (let [item    (chain/flow-item flow)
        current (:current context)
        events  (concat (:events context) [current])]
    (when-let [{:keys [because]} (chain/position-basis events item)]
      (->> because
           (remove #(= current (:event %)))
           (mapv (fn [{:keys [role event]}]
                   {:role role
                    ;; Named, so the student can find it in the chain.
                    :id (some-> (:has-identifier event) name)
                    :date (get-in event [:has-date :date])
                    :assertions (select-keys event [:allows :is-allowed-by :receives
                                                    :consumes :creates :provides])}))
           (take 2)
           vec))))

(defn- event-by-id [context id]
  (when id
    (first (filter #(= (name id) (some-> (:has-identifier %) name)) (:events context)))))

(defn source-id
  "The event a report selects: `reports` carries it as :source (the
   single pick of SELECTION-AND-CALCULATION.org, step 4)."
  [context]
  (some-> (get-in context [:current :reports :source]) name not-empty))

(defn- open-prepaid
  "The prepayment an adjustment is adjusting: the one made in the event
   the report selects, else the open one in the record."
  [context]
  (let [ps (chain/promises-of (:events context) :prepaid)]
    (or (when-let [id (source-id context)]
          (first (filter #(= id (chain/promise-event-id (:id %))) ps)))
        (first ps))))

(defn- item-name
  "An item as prose: the printer keeps its hyphen."
  [item]
  (get {"t-shirt-printer" "t-shirt printer" "logo-design" "logo design"}
       (str item) (str/replace (str item) "-" " ")))

(defn- source-asset
  "The capital asset a depreciation report selects, else the record's."
  [context]
  (let [as (chain/capital-assets (:events context))]
    (or (when-let [id (source-id context)] (first (filter #(= id (:id %)) as)))
        (first as))))

(defn- period-of
  "The reporting year the report date falls in."
  [as-of]
  (when as-of
    (let [y (subs as-of 0 4)] {:from (str y "-01-01") :to as-of})))

(defn share-of-source
  "What this period's share of the selected event comes to, for the two
   bases that read a source: the prepayment's months at its cost per
   month, or the asset's life. -> calc result map, or nil."
  [params context]
  (let [basis (some-> (:basis params) name)
        as-of (get-in context [:current :has-date :date])
        {:keys [from]} (period-of as-of)]
    (case basis
      "time-based"
      (when-let [p (open-prepaid context)]
        (calc/time-share {:amount (:amount p) :months (:months p) :from (:date p)
                          :period-from from :to as-of}))
      "systematic-allocation"
      (when-let [a (source-asset context)]
        (let [ev (event-by-id context (:id a))
              life (or (chain/useful-life ev) {})]
          (calc/life-share {:cost (:cost a) :salvage (:salvage life) :years (or (:years life) (:useful-life params))
                            :from (:date a) :period-from from :to as-of})))
      nil)))

(defn source-working
  "The facts the share is worked out from, in words, without the figure:
   the student does the arithmetic, and the check says whether it came
   out right."
  [params context]
  (let [basis (some-> (:basis params) name)
        as-of (get-in context [:current :has-date :date])
        money (fn [x] (format "$%,.0f" (double x)))]
    (case basis
      "time-based"
      (when-let [p (open-prepaid context)]
        (let [s (share-of-source params context)]
          [(str (chain/promise-event-id (:id p)) ": paid " (money (:amount p)) " on " (:date p)
                (when (:counterparty p) (str " to " (:counterparty p)))
                " for " (:months p) " months of " (:item p) ".")
           (str "From " (:date p) " through the report date, " as-of ": " (:months s) " of those months.")]))
      "systematic-allocation"
      (when-let [a (source-asset context)]
        (let [ev (event-by-id context (:id a))
              life (chain/useful-life ev)
              s (share-of-source params context)]
          [(str (:id a) ": bought the " (item-name (:item a)) " on " (:date a) " for " (money (:cost a))
                (if life
                  (str "; useful life " (:years life) " years, "
                       (if (and (:salvage life) (pos? (:salvage life))) (str "salvage value " (money (:salvage life))) "no salvage value") ".")
                  "."))
           (str "From " (:date a) " through the report date, " as-of ": " (:months s) " months.")]))
      nil)))

(defn- settled-promise
  "The open promise this event's `fulfills` names, read from the record.

   The event itself is set aside first. A recorded payment is part of the
   record it is re-derived against, and its own `fulfills` would otherwise
   report the promise it keeps as already kept."
  [context]
  (when-let [id (chain/kept-promise (:current context))]
    (let [current (:current context)
          events  (remove #(or (= % current)
                               (and (:has-identifier current)
                                    (= (:has-identifier %) (:has-identifier current))))
                          (:events context))]
      (first (filter #(= id (:id %)) (chain/promises events))))))

(defn- settled-account
  "The account keeping the named promise clears, when it is a promise of
   a kind this side can clear; otherwise a label saying what is missing."
  [side context]
  (let [p     (settled-promise context)
        kinds (if (= :debit side)
                #{:payable :borrowing :declared :accrued}
                #{:receivable :lending :earned})]
    (cond
      (nil? (get-in context [:current :fulfills :event]))
      "(which promise does this keep?)"
      (nil? p)
      "(no open promise by that name)"
      (not (contains? kinds (:kind p)))
      (if (= :debit side) "(that promise is not a debt)" "(that promise is not owed to the business)")
      ;; An accrual's promise names its party, and the party named the
      ;; account when the accrual was made -- Wages Payable, Interest
      ;; Payable, Interest Receivable -- so keeping it clears that one.
      :else
      (or (get {[:accrued "employees"] "Wages Payable"
                [:accrued "lender"]    "Interest Payable"
                [:earned  "borrower"]  "Interest Receivable"}
               [(:kind p) (:party p)])
          (get chain/promise-accounts (:kind p))))))

(defn- prepaid-expense-account
  "What to call the expense when a prepayment is used up. Named for what
   was bought, which the record says -- a year of rent used up is Rent
   Expense, and calling it Insurance Expense because insurance is the
   usual example would contradict the narrative the student just read."
  [context]
  (if-let [service (some-> (open-prepaid context) :item name str/trim not-empty)]
    (str (str/upper-case (subs service 0 1)) (subs service 1) " Expense")
    ;; Nothing in the record says what was paid for ahead. Insurance is
    ;; the case the classification documents, and the one every worked
    ;; example uses.
    "Insurance Expense"))

(defn- reported-check
  "Does the figure on an adjusting entry agree with the method that
   produced it?

   The student names a basis, works the calculation, and the result goes
   on the `reports` assertion. Until now nothing looked at the two
   together, so a student could age the receivables, read $102.50 off the
   schedule, and then post a percent-of-sales figure — and the entry took
   it. With three bad-debt methods on offer that is no longer a remote
   possibility.

   What is checked is arithmetic, never judgment. The rate against an age
   class is the student's to set and this does not second-guess it; what
   it asks is whether the number carried to the entry is the number those
   rates imply. Where the inputs are not recorded there is nothing to
   check and nothing is claimed.

   -> {:ok? bool :expected n :basis s} or nil"
  [params context]
  (let [basis  (some-> (:basis params) name)
        inputs (:inputs params)
        events (:events context)
        amount (num-or-nil (:amount params))
        as-of  (get-in context [:current :has-date :date])
        expected
        (case basis
          ;; Both of these read the record rather than a typed input, so
          ;; they can be checked even when no inputs were recorded.
          "estimation"
          (some-> (seq (chain/promises-of events :receivable))
                  (->> (map #(hash-map :amount (:amount %) :confidence (:confidence %)))
                       calc/estimation :value))

          "aging"
          (when (and as-of (seq (:rates inputs)))
            (:value (calc/aging (chain/aging events as-of)
                                (:rates inputs)
                                (:existing-allowance inputs))))

          "percent-of-sales"
          (when-let [pct (num-or-nil (:bad-debt-percent inputs))]
            (let [total (:total (chain/credit-sales events as-of))]
              (when (and total (pos? total))
                (:value (calc/percent-of-sales {:credit-sales total :bad-debt-percent pct})))))

          ("time-based" "systematic-allocation")
          (or (:value (share-of-source params context))
              (when (seq inputs) (:value (calc/result basis inputs))))

          (when (seq inputs) (:value (calc/result basis inputs))))]
    (when (and amount expected)
      {:basis basis
       :expected expected
       ;; To the cent. Anything looser would pass a figure that is merely
       ;; near the right one, and an entry is not near-balanced.
       :ok? (< (Math/abs (- (double amount) (double expected))) 0.005)})))

(defn- resolve-line-account
  "An :account of :position is resolved from the chain, and so is the
   expense a prepayment turns into; anything else is the literal label
   the rule names."
  [account flow context]
  (case account
    :settled-debt  (settled-account :debit context)
    :settled-claim (settled-account :credit context)
  (if (= :prepaid-service account)
    (prepaid-expense-account context)
  (if (= :position account)
    (or (when-let [pos (resolve-position flow context)]
          (if (= :finished-goods pos)
            (chain/ready-goods-account (concat (:events context) [(:current context)])
                                       (chain/flow-item flow))
            (chain/position-account
              pos
              (chain/flow-item flow)
              (:item-kinds context)
              (chain/item-denomination
                (concat (:events context) [(:current context)])
                (chain/flow-item flow)))))
        ;; Not an account. The record has not said what this thing is,
        ;; and naming it something plausible would paper over exactly the
        ;; gap the student needs to see.
        "(not yet classified)")
    account))))

(defn- resolve-line-text
  [text flow context]
  (if (= :position text)
    (or (some-> (resolve-position flow context) position-texts)
        "Nothing in this event says what having this allows, so the record has no name for it yet. `allows` says it: providing the goods as they are (merchandise), consuming them to make something (raw materials), or consuming and creating other things while this is still there (equipment).")
    text))

(defn- account-kind
  "What kind of thing an account name stands for. The kind is read off
   the label -- a translation, like the label itself."
  [account]
  (let [a (str account)]
    (cond (re-find #"(?i)revenue" a)                         (if (re-find #"(?i)deferred|unearned" a) :liability :revenue)
          (re-find #"(?i)expense|cost of goods" a)            :expense
          (re-find #"(?i)payable|deferred|unearned|note" a)    :liability
          (re-find #"(?i)capital|equity|stock|retained" a)     :equity
          (re-find #"not yet classified" a)                    nil
          :else                                                :asset)))

(defn- side-sentence
  "The side of a line, as a consequence rather than a convention to
   memorize. The assertions say two things: the direction -- more of it
   (received, made) or less (provided, used up) -- and what kind of
   thing it is. The only ingredient that is not asserted is the
   convention itself: assets and expenses have their home on the left,
   claims on the business and revenue on the right, and a thing grows on
   its home side."
  [side account]
  (when-let [kind (account-kind account)]
    (let [left?  (contains? #{:asset :expense} kind)
          debit? (= :debit side)
          more?  (= left? debit?)
          noun   (case kind :asset "an asset" :expense "an expense" :liability "a claim on the business"
                            :equity "the owners' claim" :revenue "revenue")
          home   (if left? "left" "right")]
      (str (if more? "More of " "Less of ") noun " — home side " home ": "
           (if debit? "debit" "credit") "."))))

(defn- chain-physicals
  "Physical flows under an assertion, as {:item :units}, either shape."
  [v]
  (for [f (cond (nil? v) [] (sequential? v) v :else [v])
        :when (= "physical-unit" (some-> (:unit f) name))
        :let [item (chain/flow-item f)]
        :when item]
    {:item item}))

(defn derive-je
  "Derive a journal entry from the student's selected assertions.

   selections: {assertion-code {param-key value}} (as sent to /classify)
   variables:  the problem's variables map (for the :amount fallback)

   Returns
   {:lines         [{:side :debit|:credit :account s :amount n|nil
                     :provenance [codes] :rule-id kw :rule-text s
                     :entry-label s|nil}]
    :placeholders  [{:side kw :prompt s}]   ;; the missing-side prompts
    :context       [{:code kw :role s}]
    :not-reflected [{:code kw :text s}]
    :totals        {:debits n :credits n :balanced? bool}}

   context: optional {:cost-basis {item {:unit-cost n}}} -- what prior
   events establish the goods cost. Supplying it lets the cost lines be
   priced from the record; omitting it leaves them honestly unpriced.

   Faithful derivation: no reference to any 'correct' classification."
  ([selections variables] (derive-je selections variables nil))
  ([selections variables context]
  (let [selections (into {} (map (fn [[k v]] [(keyword k) (or v {})]) selections))
        context (assoc context :current selections)
        ;; The name `context` is reused below for the context ROLES the
        ;; entry shows; keep the chain under its own name.
        chain-ctx context
        ;; One firing per matching FLOW, not per assertion: consuming a
        ;; blank shirt and an ink cartridge is two things consumed, and
        ;; the entry needs a line for each.
        fired (mapcat (fn [rule]
                        (let [{:keys [assertion params]} (:when rule)
                              flows (as-flows (get selections assertion))
                              hits  (filterv #(and (params-match? % (or params {}))
                                                   ;; A rule may ask what the thing IS,
                                                   ;; read off the chain, not just what
                                                   ;; the flow says about it.
                                                   (or (nil? (:position rule))
                                                       (= (:position rule) (resolve-position % context)))
                                                   ;; ...and whether it has physical
                                                   ;; substance, which is what separates
                                                   ;; depreciation from amortization.
                                                   ;; Silence is read as physical: the
                                                   ;; ordinary case, and what every entry
                                                   ;; written before this assumed.
                                                   (or (nil? (:denomination rule))
                                                       (= (:denomination rule)
                                                          (or (chain/item-denomination
                                                                (concat (:events context) [(:current context)])
                                                                (chain/flow-item %))
                                                              :physical))))
                                             flows)
                              {:keys [ok? used]} (context-satisfied? selections (or (:context rule) {}))]
                          (when (and ok? (seq hits))
                            (mapv (fn [flow]
                                    (assoc rule :matched assertion
                                                :matched-params flow
                                                :context-used used))
                                  hits))))
                      rulebook)
        lines (mapv (fn [{:keys [line amount matched matched-params context-used id text entry-label]}]
                      (let [;; What a thing RECEIVED is, this event has to say.
                            ;; The chain had it placed already -- a press
                            ;; that consumes blanks makes every later crate
                            ;; of blanks an input -- so the entry came out
                            ;; right before the student had said why the
                            ;; business bought them, while the grader,
                            ;; rightly, still wanted `expects`. Intent is a
                            ;; fact about each purchase. Production and
                            ;; sales still read the chain: what happens to
                            ;; goods later is a fact about the record.
                            ;; Only for the line that places the goods: a
                            ;; collection's cash is matched on receives too,
                            ;; and it needs the record to find the promise it
                            ;; keeps.
                            context (if (and (= :receives matched) (= :position (:account line)))
                                      (assoc context :events [])
                                      context)
                            {:keys [quantity unresolved? unresolved-reason needs-lot?]}
                            (resolve-amount amount matched matched-params selections variables context)
                            ;; What in THIS event said what the goods are: the
                            ;; purpose for stock, the capability for a machine.
                            ;; It chose the account, so it is under the line --
                            ;; not listed below as recorded but not reflected.
                            placed-by (when (and (= :receives matched) (= :position (:account line)))
                                        (case (resolve-position matched-params context)
                                          (:raw-materials :finished-goods) (cond
                                                                             ;; what having them allows (2026-12-03)
                                                                             (contains? selections :allows) [:allows]
                                                                             ;; an older record's purpose
                                                                             (contains? selections :expects) [:expects])
                                          :capital (when (contains? selections :allows) [:allows])
                                          nil))
                            prov (vec (distinct
                                        (concat [matched] placed-by context-used
                                                ;; Where the money came from, when the
                                                ;; line is measured by an amount this
                                                ;; assertion does not itself carry.
                                                (when (contains? #{:monetary :flow} amount)
                                                  (keep identity [(monetary-source selections)])))))]
                        {:side (:side line)
                         :account (resolve-line-account (:account line) matched-params context)
                         ;; What the line is about, for telling two lines
                         ;; in one account apart (blank shirts and ink).
                         :item (when (:physical-item matched-params)
                                 (item-phrase (chain/flow-item matched-params)))
                         ;; The typed quantity is the real value; :amount is
                         ;; its scalar projection, kept for the wire and the
                         ;; ledger. Every posted amount is money by
                         ;; construction -- resolve-amount admits no other
                         ;; denomination.
                         :quantity quantity
                         :amount (:value quantity)
                         :amount-unit (get-in quantity [:unit :unit-type])
                         :unresolved? unresolved?
                         :unresolved-reason unresolved-reason
                         ;; This line is not merely unpriced: there is
                         ;; something the student can go and do about it.
                         :needs-lot? (boolean needs-lot?)
                         :provenance prov
                         ;; Drill-down payload: the assertions themselves,
                         ;; so a student opening this line finds assertions
                         ;; underneath and nothing else.
                         :assertions (select-keys selections prov)
                         ;; Where the figure came from a calculation, whether
                         ;; it is the figure that calculation comes to.
                         :check (when (= :reported amount)
                                  (reported-check matched-params context))
                         :rule-id id
                         :rule-text (let [account (resolve-line-account (:account line) matched-params context)
                                          base    (resolve-line-text text matched-params context)
                                          side    (side-sentence (:side line) account)]
                                      (if side (str base " " side) base))
                         ;; Why this account, when the reason is not in
                         ;; this event.
                         :established-by (seq (concat
                                             (when (= :position (:account line))
                                               (established-elsewhere matched-params context))
                                             ;; And the prepayment an adjustment
                                             ;; is adjusting: the event that
                                             ;; decided both the amount and the
                                             ;; name of the expense.
                                             (when (= :prepaid-service (:account line))
                                               (when-let [id (:id (open-prepaid context))]
                                                 (when-let [ev (first (filter #(= id (some-> (:has-identifier %) name))
                                                                              (:events context)))]
                                                   [{:date (get-in ev [:has-date :date])
                                                     :id id
                                                     :role :prepaid
                                                     :assertions (select-keys ev [:provides :requires :expects :has-counterparty])}])))
                                             ;; And the promise a payment or a
                                             ;; collection keeps: the event that put
                                             ;; the debt or the claim on the books.
                                             (when (contains? #{:settled-debt :settled-claim} (:account line))
                                               (when-let [id (:id (settled-promise context))]
                                                 (when-let [ev (first (filter #(= id (some-> (:has-identifier %) name))
                                                                              (:events context)))]
                                                   [{:date (get-in ev [:has-date :date])
                                                     :id id
                                                     :role :promise
                                                     :assertions (select-keys ev [:provides :receives :requires :reports :has-counterparty])}])))
                                             ;; A cost line taken from a named batch
                                             ;; shows the batch: the event that made
                                             ;; or bought these units, and its price.
                                             (when (and (contains? #{:cost-basis :input-cost} amount) (:from-event matched-params))
                                               (let [id (name (:from-event matched-params))
                                                     ev (first (filter #(= id (some-> (:has-identifier %) name))
                                                                       (:events context)))
                                                     uc (get-in context [:cost-basis :by-event id :unit-cost])]
                                                 (when ev
                                                   [{:date (get-in ev [:has-date :date])
                                                     :batch id
                                                     :unit-cost uc
                                                     :assertions (select-keys ev [:receives :consumes :creates :provides :allows])}])))))
                         :entry-label entry-label}))
                    fired)
        ;; Debits before credits, within each entry.
        ;;
        ;; Lines come out in rulebook order, which is an artefact of how
        ;; the rules happen to be written: a cash purchase fired
        ;; `:cash-out` before `:goods-in` and so presented the credit
        ;; first. A sale posts TWO entries -- the revenue recognition and
        ;; the cost recognition -- and they must not be interleaved, so
        ;; the grouping is by `:entry-label`, in the order each label
        ;; first appears, and only the sides are ordered within a group.
        ;;
        ;; Only the sale's own rules carry a label. The other side of the
        ;; revenue -- Cash, or Accounts Receivable -- is written by a rule
        ;; that serves every exchange and has none, so it formed a group
        ;; of its own, placed wherever the rulebook first reached it: on
        ;; a credit sale, below the cost of goods, with the revenue it
        ;; balances two lines away. An unlabelled line belongs to the
        ;; first entry, the exchange itself.
        lines (let [primary     (some :entry-label lines)
                    group-of    #(or (:entry-label %) primary)
                    group-order (reduce (fn [m l]
                                          (let [g (group-of l)]
                                            (if (contains? m g)
                                              m
                                              (assoc m g (count m)))))
                                        {} lines)]
                (vec (sort-by (juxt #(get group-order (group-of %))
                                    #(if (= :debit (:side %)) 0 1))
                              lines)))
        line-producing (set (mapcat :provenance lines))
        ;; Context assertions that shaped lines (or always-context ones)
        context (vec (keep (fn [[code role]]
                             (when (contains? selections code)
                               {:code code :role role}))
                           context-roles))
        context-codes (set (map :code context))
        claim? (fn [code]
                 (= :claim (get-in (params->quantity (get selections code)) [:unit :unit-type])))
        not-reflected (vec (keep (fn [code]
                                   (when-not (or (line-producing code)
                                                 (context-codes code))
                                     {:code code
                                      :text (cond
                                              ;; A forecast of what the goods will be provided for, whatever
                                              ;; else the purchase promises: recorded, no line.
                                              (and (= :expects code)
                                                   (= "provides" (some-> (get-in selections [:expects :action]) name))
                                                   (= "physical-unit" (some-> (get-in selections [:expects :unit]) name)))
                                              "A forecast: what the business expects to provide these goods for. It moves nothing, so nothing is posted here. What decided the account is `allows`. The record holds the forecast, and each sale out of this batch fulfills part of it."

                                              ;; The forecast a sale fulfills, stated from its batch.
                                              (and (= :fulfills code)
                                                   (= "expects" (some-> (get-in selections [:fulfills :action]) name)))
                                              "This sale fulfills the forecast made when these goods came in. That adds no line: the revenue and the cost above are the sale itself. The record uses it to say how far the forecast has been fulfilled."

                                              ;; A probability on the business's OWN
                                              ;; promise: recorded, never a line, and
                                              ;; under 100% it says something about
                                              ;; the business rather than anyone else.
                                              (and (= :expects code)
                                                   (= "provides" (get-in selections [:requires :action])))
                                              (let [conf (num-or-nil (get-in selections [:expects :confidence]))]
                                                (str "A probability on the business's own promise. The entry is the same with or without it — the business decides whether it delivers, so there is nothing here for recognition to turn on."
                                                     (when (and conf (< conf 100))
                                                       " Under 100% on your own promise is worth a second look: it says the business is not sure it will pay, which is about the business, not the counterparty.")))
                                              ;; A claim on the business is countable and
                                              ;; recorded, and double-entry has no line for
                                              ;; it. Who owns the business, and how much of
                                              ;; it, is not something a journal entry can
                                              ;; say -- the ownership schedule is computed
                                              ;; from the record instead.
                                              ;; Money went out and the vendor is to
                                              ;; deliver: the expectation is about them,
                                              ;; and what it feeds is not an allowance.
                                              (and (= :expects code)
                                                   (= "receives" (get-in selections [:requires :action]))
                                                   (not= "monetary-unit" (get-in selections [:requires :unit])))
                                              "A probability is not a money amount, so nothing is posted here. `requires` does the work in this entry — the vendor's promise is what the business paid for, and it is what sits on the books as a prepaid asset. What this number does is later: as the term runs the asset is used up and expensed, and if the vendor fails to deliver the business will have recorded, in advance, how sure it was."

                                              ;; A forecast beside the allowance that
                                              ;; placed the goods: recorded, no line.
                                              (and (= :expects code)
                                                   (get-in selections [:allows :action])
                                                   (contains? #{"consumes" "provides"} (get-in selections [:expects :action])))
                                              "A forecast is not a money amount, so nothing is posted here. What decided the account is `allows`: what having the goods makes possible. This expectation says how the business thinks that will go, and the record keeps it to compare against what happens."

                                              ;; A purpose for goods the business MADE:
                                              ;; they are finished goods because they were
                                              ;; made, so the purpose places nothing.
                                              (and (= :expects code)
                                                   (contains? selections :creates)
                                                   (not (contains? selections :receives))
                                                   (contains? #{"consumes" "provides"} (get-in selections [:expects :action])))
                                              "A probability is not a money amount, so nothing is posted here, and this expectation does not change the entry either: what the business made is finished goods because it made it. What it records is the plan — to sell what was made — and how firm that plan is. It stays in the record, and a later sale can be compared with it."

                                              ;; A purpose, with a number on it: what
                                              ;; the goods are for is what placed them,
                                              ;; and the number says how firm the plan is.
                                              (and (= :expects code)
                                                   (nil? (:requires selections))
                                                   (contains? #{"consumes" "provides"} (get-in selections [:expects :action])))
                                              "A probability is not a money amount, so nothing is posted here. What this expectation says — what the goods are for — is what decided their account; the number beside it records how firm the plan is, and it stays in the record for comparison with what the business actually did."

                                              ;; Something made in-house: what it allows
                                              ;; is true, and decides nothing about its cost.
                                              (and (= :allows code) (contains? selections :creates))
                                              "`allows` records what this lets the business do — print the design onto shirts. That is true, and the record keeps it, so a later production can point back here with `is-allowed-by`. It does not change today's entry. The design was made in-house, so what it cost is the designer's wages, an expense, whatever it allows. Bought from someone else, the same design would be an asset, Design (Intangible Asset)."

                                              (claim? code)
                                              "Double-entry measures in money, and 200 units is a count rather than an amount — that is the monetary unit assumption doing its job, and it is what keeps every entry addable. The units stay in your record, and the ownership schedule is worked out from them."

                                              :else
                                              (get not-reflected-texts code
                                                   "No rule in the rulebook produces a journal-entry line from this assertion as it stands."))}))
                                 (keys selections)))
        sum-side (fn [side]
                   (reduce + 0 (keep #(when (= side (:side %)) (:amount %)) lines)))
        debits (sum-side :debit)
        credits (sum-side :credit)
        has-debit? (some #(= :debit (:side %)) lines)
        has-credit? (some #(= :credit (:side %)) lines)
        placeholders (cond-> []
                       (and has-debit? (not has-credit?))
                       (conj {:side :credit
                              :prompt "Something must balance this. What did the business give up, or come to owe — and who was on the other side? The assertions do not say yet."})
                       (and has-credit? (not has-debit?))
                       (conj {:side :debit
                              :prompt "Something must balance this. What did the business get, or settle — and who from? The assertions do not say yet."}))]
    {;; What a report can be about: the events an adjustment selects.
     ;; Prepayments and long-lived assets now; hires, notes and
     ;; receivables as their lessons are rebuilt.
     :sources (vec (concat
                     (for [p (chain/promises-of (:events chain-ctx) :prepaid)
                           :let [id (chain/promise-event-id (:id p))]]
                       {:id id :kind "prepaid"
                        :label (str id " — " (:months p) " months of " (:item p) " paid " (:date p)
                                    (when (:amount p) (str ", " (format "$%,.0f" (double (:amount p))))))})
                     (for [a (chain/capital-assets (:events chain-ctx))]
                       {:id (:id a) :kind "capital"
                        :label (str (:id a) " — the " (item-name (:item a)) " bought " (:date a)
                                    (when (:cost a) (str ", " (format "$%,.0f" (double (:cost a))))))})))
     ;; The facts a report's share is worked out from, once it names
     ;; what it is about and how.
     :working (when-let [r (:reports selections)]
                (when (and (:source r) (:basis r))
                  (source-working r {:events (:events chain-ctx) :current (assoc selections :has-date (:has-date selections))})))
     ;; What the record still owes or is owed, for `fulfills` to name --
     ;; every open promise. An advance or a prepayment is kept by
     ;; delivering rather than paying, so it has no account a payment
     ;; clears, but it is kept all the same, and named the same way.
     ;; The forecast this sale fulfills, once its batch is named: stated
     ;; in the sentence, not asked for a second time.
     :fulfilment (chain/forecast-fulfilled
                   selections
                   (into {} (keep (fn [e] (when-let [i (:has-identifier e)] [(name i) e]))) (:events chain-ctx)))
     :open-promises (vec (for [p (chain/promises (:events chain-ctx))]
                           (cond-> (assoc (select-keys p [:id :kind :date :due-date :amount :counterparty])
                                          ;; The event the promise was made in, for the label.
                                          :event (chain/promise-event-id (:id p)))
                             (get chain/promise-accounts (:kind p))
                             (assoc :account (get chain/promise-accounts (:kind p))))))
     :holdings (vec (for [it (distinct (keep :item (mapcat (fn [ev] (concat (chain-physicals (:receives ev)) (chain-physicals (:creates ev))))
                                                            (:events chain-ctx))))
                          ;; Only what can go out: materials and goods. A
                          ;; printer is on hand too, but nobody sells it
                          ;; by the batch.
                          :when (contains? #{:raw-materials :finished-goods :work-in-process}
                                           (chain/inventory-position (:events chain-ctx) it))
                          b (chain/batches (:events chain-ctx) it)
                          :when (pos? (:left b))]
                      (assoc b :item it :unit-cost (get-in chain-ctx [:cost-basis :by-event (:id b) :unit-cost]))))
     :batches (let [items (distinct (keep chain/flow-item (concat (as-flows (:provides selections))
                                                                (as-flows (:consumes selections)))))]
               (into {} (for [it items
                              :let [bs (chain/batches (:events chain-ctx) it)]
                              :when (seq bs)]
                          [it (mapv #(assoc % :unit-cost (get-in chain-ctx [:cost-basis :by-event (:id %) :unit-cost])) bs)])))
     ;; What customers owe, aged at the date the student is standing on.
     ;; Sent with the derivation because the record is already here: the
     ;; aged schedule is a reading of the same events the entry is, and
     ;; needs no store of its own and no second round trip.
     :aged-receivables (let [as-of (or (get-in selections [:has-date :date])
                                       (get-in chain-ctx [:current :has-date :date]))]
                         (when as-of
                           (let [rows (chain/aging (:events chain-ctx) as-of)]
                             (when (some (comp pos? :total) rows)
                               {:as-of as-of :rows rows}))))
     ;; And what was sold on credit up to that date, for the method that
     ;; asks about sales rather than about what is still owed.
     :credit-sales (let [as-of (or (get-in selections [:has-date :date])
                                   (get-in chain-ctx [:current :has-date :date]))]
                     (when as-of
                       (let [cs (chain/credit-sales (:events chain-ctx) as-of)]
                         (when (pos? (:total cs)) (assoc cs :as-of as-of)))))
     :lines lines
     :placeholders placeholders
     :context context
     :not-reflected not-reflected
     ;; Lines the assertions do not price. Never invent a figure for
     ;; these -- surfacing them IS the lesson (the cost of goods sold
     ;; lives in the production events, not in this exchange).
     :unresolved (vec (keep (fn [l] (when (:unresolved? l)
                                      {:account (:account l) :side (:side l)
                                       :rule-id (:rule-id l)
                                       :reason (:unresolved-reason l)}))
                            lines))
     :totals {:debits debits
              :credits credits
              :balanced? (and (pos? (+ debits credits))
                              (== debits credits)
                              (empty? placeholders))
              :fully-priced? (and (pos? (+ debits credits))
                                  (== debits credits)
                                  (empty? placeholders)
                                  (not-any? :unresolved? lines))}})))

;; ---------------------------------------------------------------------------
;; The canonical entry -- one shape, used by feedback, ledger and statements
;; ---------------------------------------------------------------------------

(defn derive-entry
  "The journal entry for a set of assertions, in the one shape the rest
   of the system stores and renders.

   This is the single authority for BOTH which lines exist and what they
   are worth. Nothing downstream may re-derive an amount, and nothing
   may parse one back out of a display string -- that round trip is what
   let a physical count be banked as dollars.

   {:lines [{:side :debit :account s :amount n|nil :amount-unit :monetary|nil
             :unresolved? bool :provenance [codes] :rule-id kw :rule-text s
             :entry-label s|nil}]
    :amount        n|nil    ;; the transaction's monetary amount
    :balanced?     bool
    :fully-priced? bool     ;; balanced AND every line carries an amount
    :unresolved    [...]
    :covered?      bool}    ;; did the rulebook produce any line at all?"
  ([selections] (derive-entry selections {} nil))
  ([selections variables] (derive-entry selections variables nil))
  ([selections variables context]
   (let [d    (derive-je selections variables context)
         sel  (into {} (map (fn [[k v]] [(keyword k) (or v {})]) selections))
         qty  (monetary-amount sel variables)]
     {:lines         (:lines d)
      :quantity      qty
      :amount        (:value qty)
      :balanced?     (get-in d [:totals :balanced?])
      :fully-priced? (get-in d [:totals :fully-priced?])
      :unresolved    (:unresolved d)
      :covered?      (boolean (seq (:lines d)))})))
