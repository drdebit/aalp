(ns assertive-app.classification
  "Core classification engine for matching assertions to transaction types."
  (:require [clojure.set]
            [clojure.string]
            [assertive-app.je-derive :as je-derive]
            [assertive-app.calc :as calc]
            [assertive-app.cost-basis :as cost]
            [assertive-app.chain :as chain]))

;; Helper function to create assertion code -> label lookup
(defn- assertion-code-to-label
  "Creates a map from assertion codes to their human-readable labels"
  [assertions-map]
  (into {}
        (for [[_domain assertions] assertions-map
              assertion assertions]
          [(:code assertion) (:label assertion)])))

;; ==================== Physical Items: Single Source of Truth ====================
;; This is the authoritative definition for all physical items in the system.
;; All dropdown options, account mappings, hints, and labels derive from this.

(def physical-items
  "Unified definition of physical items with their properties and account mappings.
   This is the SINGLE SOURCE OF TRUTH for all item-related data in the system.

   Classification Properties:
   - :label - Human-readable name
   - :description - What this item is (shown in hints)
   - :account - Journal entry account when receiving this item
   - :provides-account - Account when providing/selling (defaults to Revenue)
   - :account-type - :asset, :revenue, :expense for classification
   - :enables - What this item allows [:production, :sale, :capability]
   - :available-for - Which assertions can use this [:provides, :receives]
   - :unlock-level - Level at which the item→account mapping is revealed in feedback

   Simulation Properties:
   - :unit-cost - Cost per unit in simulation (nil for non-purchasable items)
   - :category - :raw-material, :equipment, :finished-good, :service
   - :sellable? - Can this item be sold?
   - :purchasable? - Can this item be purchased?"
  {:blank-tshirts
   {:label "Blank T-Shirts"
    :description "raw materials for production"
    :account "Raw Materials Inventory"
    :account-type :asset
    :enables [:production]
    :available-for #{:provides :receives}
    :unlock-level 0
    ;; Simulation properties
    :unit-cost 5
    ;; A shop that sells blanks on sells them at this. Without it every
    ;; practice narrative priced a blank shirt at $25 -- the price of a
    ;; PRINTED one -- while the same company's record showed it buying
    ;; them at $5 and selling at $9.
    :sell-price 9
    :category :raw-material
    :purchasable? true
    :sellable? false}

   :ink-cartridges
   {:label "Ink Cartridges"
    :description "supplies for production"
    :account "Raw Materials Inventory"
    :account-type :asset
    :enables [:production]
    :available-for #{:provides :receives}
    :unlock-level 0
    ;; Simulation properties
    :unit-cost 25
    :category :raw-material
    :purchasable? true
    :sellable? false}

   :t-shirt-printer
   {:label "T-shirt Printer"
    :description "equipment enabling production"
    :account "Equipment"
    :account-type :asset
    :enables [:capability]
    :available-for #{:receives}
    :unlock-level 0
    ;; Simulation properties
    :unit-cost 3000
    :category :equipment
    :purchasable? true
    :sellable? false}

   :logo-design
   {:label "Logo Design"
    :description "a design to print on shirts"
    :account "Design (Intangible Asset)"
    :account-type :asset
    :enables [:capability]
    :available-for #{:receives}
    :unlock-level 0
    :unit-cost 400
    :category :intangible
    :purchasable? false
    :sellable? false}

   :printed-tshirts
   {:label "Printed T-Shirts"
    :description "finished goods for sale"
    :account "Finished Goods Inventory"
    :provides-account "Sales Revenue"
    :account-type :asset
    :enables [:sale]
    :available-for #{:provides :receives}
    :unlock-level 0  ;; Must be level 0 since cash-sale template is level 0
    ;; Simulation properties
    :unit-cost nil  ;; Not directly purchasable
    :sell-price 25
    :category :finished-good
    :purchasable? false
    :sellable? true}}
   ;; Note: Services removed from physical-items - use effort-unit for service transactions
   )

;; ==================== Unit Type Options ====================
;; Single source of truth for unit type dropdown options used across assertions

(def unit-type-options
  "Standard unit type options for provides/receives/requires/expects assertions.

   `ownership-units` counts a claim on the business rather than a thing
   the business holds. It is a real denomination: 200 units is a
   quantity, it adds, and two holders' units are commensurable. A
   PERCENTAGE is not -- it is a ratio whose denominator moves every time
   anyone else is issued units, so a holder's percentage changes without
   that holder asserting anything. Percentage is a position, computed at
   a date, in the same way work in process is. Assert the units; report
   the ratio."
  [{:value "monetary-unit" :label "Cash/Money"}
   {:value "physical-unit" :label "Physical Units"}
   {:value "time-unit" :label "Time"}
   {:value "effort-unit" :label "Effort/Labor"}
   {:value "service-unit" :label "Service (work done for the business)"}
   {:value "ownership-units" :label "Ownership Units (shares/membership)"}])

;; Derived helpers for simulation
(def purchasable-inventory-items
  "Items that can be purchased in simulation mode (derived from physical-items)."
  (into {}
        (for [[k v] physical-items
              :when (and (:purchasable? v) (= :raw-material (:category v)))]
          [k v])))

(def equipment-items
  "Equipment items that can be purchased (derived from physical-items)."
  (into {}
        (for [[k v] physical-items
              :when (and (:purchasable? v) (= :equipment (:category v)))]
          [k v])))

;; Derived helpers from physical-items
(defn physical-item-options
  "Generate dropdown options for an assertion type (:provides or :receives).
   Filters items by what they're available for and optionally by unlock level."
  [assertion-type & {:keys [max-level] :or {max-level 99}}]
  (vec
   (for [[item-key item-def] physical-items
         :when (and (contains? (:available-for item-def) assertion-type)
                    (<= (:unlock-level item-def) max-level))]
     {:value (name item-key)
      ;; The bare name. Saying "(raw materials for production)" in the
      ;; dropdown hands the student the classification the record is
      ;; supposed to derive; one wrote afterward that the system "has a
      ;; lookup table" and that nothing they asserted decided anything.
      :label (:label item-def)})))

(defn all-physical-item-options
  "Every physical item, for assertions that name a thing without a
   direction -- what a capability turns into what, say, where the item is
   neither provided nor received but transformed."
  [& {:keys [max-level used-up-only?] :or {max-level 99}}]
  (vec
   (for [[item-key item-def] physical-items
         :when (and (<= (:unlock-level item-def) max-level)
                    ;; What a capability turns INTO something is used up
                    ;; doing it. A design is needed to print, and so is
                    ;; the printer, but neither is consumed the way blanks
                    ;; and ink are (Matt, 2026-10-07).
                    (not (and used-up-only?
                              (#{:intangible :equipment} (:category item-def)))))]
     {:value (name item-key)
      ;; The bare name. Saying "(raw materials for production)" in the
      ;; dropdown hands the student the classification the record is
      ;; supposed to derive; one wrote afterward that the system "has a
      ;; lookup table" and that nothing they asserted decided anything.
      :label (:label item-def)})))

(defn get-physical-item-account
  "Get the account for a physical item, considering whether providing or receiving."
  [item-key assertion-type]
  (let [item-def (get physical-items (keyword item-key))]
    (if (and (= assertion-type :provides) (:provides-account item-def))
      (:provides-account item-def)
      (:account item-def))))

(defn get-physical-item-label
  "Get the display label with account info for a physical item."
  [item-key]
  (when-let [item-def (get physical-items (keyword item-key))]
    (str (:label item-def) " (" (:account item-def) ")")))

(defn physical-item-hint-label
  "Get a hint-appropriate label showing what account the item maps to."
  [item-key]
  (when-let [item-def (get physical-items (keyword item-key))]
    (str (:label item-def) " (" (:account item-def) ")")))

(defn equipment-options
  "Generate dropdown options for equipment items (for is-allowed-by assertion)."
  [& {:keys [max-level] :or {max-level 99}}]
  (vec
   (for [[item-key item-def] physical-items
         :when (and (= (:category item-def) :equipment)
                    (<= (:unlock-level item-def) max-level))]
     {:value (name item-key)
      :label (:label item-def)})))

(defn resolve-physical-item-options
  "Resolve :derives-from-physical-items-* markers to actual options.
   Called when sending assertions to frontend."
  [assertions-map level]
  (into {}
        (for [[domain assertions] assertions-map]
          [domain
           (mapv (fn [assertion]
                   (if-let [params (:parameters assertion)]
                     (assoc assertion :parameters
                            (into {}
                                  (for [[param-key param-spec] params]
                                    [param-key
                                     (if (keyword? (:options param-spec))
                                       ;; Resolve the marker to actual options
                                       (let [options-key (:options param-spec)]
                                         (assoc param-spec :options
                                                (case options-key
                                                  :derives-from-physical-items-provides
                                                  (physical-item-options :provides :max-level level)
                                                  :derives-from-physical-items-receives
                                                  (physical-item-options :receives :max-level level)
                                                  :derives-from-physical-items-equipment
                                                  (equipment-options :max-level level)
                                                  :derives-from-physical-items
                                                  (all-physical-item-options :max-level level)
                                                  :derives-from-physical-items-used-up
                                                  (all-physical-item-options :max-level level :used-up-only? true)
                                                  ;; Default: keep as-is
                                                  (:options param-spec))))
                                       ;; A fixed list may hold choices for later
                                       ;; courses: offer what this level teaches.
                                       (if (sequential? (:options param-spec))
                                         (assoc param-spec :options
                                                (filterv #(<= (or (:level %) 0) level) (:options param-spec)))
                                         param-spec))])))
                     assertion))
                 assertions)])))

;; ==================== Calculation Schemas ====================
;; Defines the structure of calculations for each reports basis type.
;; Used by the calculation-builder UI to render appropriate input fields.

(def calculation-schemas
  "Schemas for building calculations in the reports assertion.
   Each basis type has:
   - :label - Display name for the calculation type
   - :description - Explanation of what this calculation does
   - :formula - The formula structure (for display)
   - :formula-display - Human-readable formula string
   - :inputs - Vector of input field definitions
   - :result-label - Label for the calculated result
   - :data-driven? - If true, calculation uses data from prior assertions (e.g., bad debt)
   - :data-source - For data-driven calcs, describes what data is needed"
  {:systematic-allocation
   {:label "Systematic Allocation (Depreciation or Amortization)"
    :description "Spreads the cost of a productive asset over its useful life"
    :formula [:divide [:subtract :asset-cost :salvage-value] :useful-life]
    :formula-display "(Asset Cost - Salvage Value) ÷ Useful Life"
    ;; Which asset is being written down. The calculation is identical
    ;; either way -- 2101 says intangibles are amortized "in the same way
    ;; that plant assets are depreciated" -- so naming the asset is the
    ;; only thing that can tell the entry which it is. The record already
    ;; says whether that asset has physical substance.
    :inputs [{:key :physical-item
              :label "Asset being written down"
              :type :dropdown
              :options [{:value "t-shirt-printer" :label "T-Shirt Printer"}
                        {:value "logo-design" :label "Logo Design"}]
              :required true}
             {:key :asset-cost
              :label "Asset Cost"
              :type :currency
              :placeholder "Original cost of asset"
              :required true}
             {:key :salvage-value
              :label "Salvage Value"
              :type :currency
              :placeholder "Estimated value at end of life"
              :default 0
              :required true}
             {:key :useful-life
              :label "Useful Life (years)"
              :type :number
              :min 1
              :max 50
              :required true}
             {:key :periods-per-year
              :label "Periods per Year"
              :type :dropdown
              :options [{:value 1 :label "Annual (1)"}
                        {:value 4 :label "Quarterly (4)"}
                        {:value 12 :label "Monthly (12)"}]
              :default 12
              :required true}]
    :result-label "Depreciation Expense"
    :result-suffix "per period"}

   :estimation
   {:label "Estimation (Bad Debt)"
    :description "Estimates uncollectible amounts based on confidence levels from credit sales"
    :formula [:sum-product :receivables [:subtract 1 :confidence]]
    :formula-display "Σ (Receivable Amount × (1 - Confidence))"
    :data-driven? true
    :data-source :outstanding-receivables
    :data-description "Outstanding accounts receivable with their confidence levels from credit sales"
    :inputs []  ;; No manual inputs - data comes from ledger
    :result-label "Bad Debt Expense"
    :educational-note "This calculation uses the confidence levels you assigned when recording each credit sale. Lower confidence = higher expected bad debt."}

   ;; The two the textbook examines. ACCT 2101 Topic 6 estimates bad
   ;; debts three ways -- percent of sales, percent of receivables, and
   ;; aging -- all from historical rates applied to totals. The platform
   ;; had only the confidence-driven one, which is the better estimate
   ;; and the one nobody sits an exam on. Both are offered now, against
   ;; the same receivables, so the student can see what each says.
   :percent-of-sales
   {:label "Percent of Sales (Bad Debt)"
    :description "Estimates bad debts as a percentage of the period's credit sales"
    :formula [:multiply :credit-sales [:divide :bad-debt-percent 100]]
    :formula-display "Credit Sales × Bad Debt %"
    ;; The sales figure is read off the record, not typed. The student
    ;; supplies the rate and nothing else: what was sold on credit is a
    ;; fact the chain already holds, and a mistyped total produced an
    ;; answer that was consistent with itself and wrong, which no check
    ;; could catch. It also puts this method on the same footing as the
    ;; other two, which have read the record all along.
    :data-driven? true
    :data-source :credit-sales
    :data-description "Sales made on credit this period, read from the record"
    :inputs [{:key :bad-debt-percent
              :label "Bad Debt Percentage"
              :type :percentage
              :min 0
              :max 100
              :placeholder "%"
              :required true}]
    :result-label "Bad Debt Expense"
    :educational-note "An income-statement method: it asks what share of THIS period's credit sales will not arrive, and books that as the expense. It does not look at what is already on the books, so whatever is in the allowance stays there and this is added to it."}

   :aging
   {:label "Aging of Receivables (Bad Debt)"
    :description "Estimates bad debts by how long each receivable is past due"
    :formula [:sum-product :buckets :rate]
    :formula-display "Σ (Amount in each age class × that class's rate)"
    :data-driven? true
    :data-source :aged-receivables
    :data-description "Outstanding receivables sorted by how far past due they are"
    :inputs []  ;; the rates per class are entered against the schedule
    :result-label "Allowance Required"
    :educational-note "A balance-sheet method: it works out what the ALLOWANCE should be, not the expense. The expense is the difference between that and what is already in the allowance. The older a debt, the less of it arrives — which is the same thing a confidence says, arrived at from the record rather than from a judgment."}

   :time-based
   {:label "Time-Based (Prepaid Expenses)"
    :description "Recognizes expense as time passes on a prepaid asset"
    :formula [:multiply [:divide :original-amount :total-periods] :periods-elapsed]
    :formula-display "(Original Amount ÷ Total Periods) × Periods Elapsed"
    :inputs [{:key :original-amount
              :label "Original Prepaid Amount"
              :type :currency
              :placeholder "Amount originally prepaid"
              :required true}
             {:key :total-periods
              :label "Total Periods Covered"
              :type :number
              :min 1
              :placeholder "e.g., 12 for 12-month policy"
              :required true}
             {:key :periods-elapsed
              :label "Periods Elapsed"
              :type :number
              :min 1
              :placeholder "Periods used up this adjustment"
              :required true}]
    :result-label "Expense to Recognize"
    :result-suffix "this period"}

   :accrual
   {:label "Accrual (Interest)"
    :description "Accrues interest over time based on principal, rate, and time"
    :formula [:multiply :principal [:multiply [:divide :annual-rate 100] :time-fraction]]
    :formula-display "Principal × (Annual Rate / 100) × Time Fraction"
    :inputs [{:key :principal
              :label "Principal Amount"
              :type :currency
              :placeholder "Amount owed/lent"
              :required true}
             {:key :annual-rate
              :label "Annual Interest Rate (%)"
              :type :number
              :min 0
              :max 100
              :step 0.25
              :placeholder "e.g., 6 for 6%"
              :required true}
             {:key :time-fraction
              :label "Time Fraction"
              :type :dropdown
              :options [{:value 0.0833 :label "1 month (1/12)"}
                        {:value 0.1667 :label "2 months (2/12)"}
                        {:value 0.25 :label "3 months (1/4)"}
                        {:value 0.5 :label "6 months (1/2)"}
                        {:value 1.0 :label "1 year (1)"}]
              :required true}]
    :result-label "Interest Amount"
    :result-suffix "accrued"}

   ;; Simple basis types that don't need calculation builders
   :cash-received
   {:label "Cash Received"
    :description "Revenue equals the cash received in the transaction"
    :simple? true
    :source-assertion :receives
    :result-label "Revenue Amount"}

   :cash-paid
   {:label "Cash Paid"
    :description "Expense equals the cash paid in the transaction"
    :simple? true
    :source-assertion :provides
    :result-label "Expense Amount"}

   :earned
   {:label "Performance Obligation Satisfied"
    :description "Revenue recognized when goods/services are delivered"
    :simple? true
    :source-assertion :provides
    :result-label "Revenue Amount"}

   :declared
   {:label "Declared by Board"
    :description "Distribution declared by board of directors"
    :simple? true
    :manual-entry? true
    :result-label "Dividend Amount"}})

(defn get-calculation-schema
  "Get the calculation schema for a given basis type."
  [basis]
  (get calculation-schemas (keyword basis)))

(defn calculation-requires-builder?
  "Returns true if this basis type requires the calculation builder UI."
  [basis]
  (let [schema (get-calculation-schema basis)]
    (and schema
         (not (:simple? schema))
         (or (seq (:inputs schema))
             (:data-driven? schema)))))

(defn calculate-result
  "Calculate the result for a given basis type and input values.
   Returns {:value <number> :display <formatted-string>} or {:error <message>}.

   The arithmetic lives in assertive-app.calc, because the derivation
   checks the student's figure against the same formulas and two copies
   of one formula would let a wrong figure agree with itself."
  [basis inputs]
  (when (get-calculation-schema basis)
    (try
      (if-let [r (calc/result basis inputs)]
        (assoc r :display (format "$%.2f" (double (:value r))))
        (case (keyword basis)
          (:estimation :aging)
          {:error "This one reads the record - use calculate-bad-debt or calculate-aging"}
          {:value (:amount inputs)
           :display (format "$%.2f" (double (or (:amount inputs) 0)))}))
      (catch Exception e
        {:error (str "Calculation error: " (.getMessage e))}))))

(defn calculate-bad-debt
  "Bad debt expense from outstanding receivables and the confidences
   recorded on them."
  [receivables]
  (let [r (calc/estimation receivables)]
    (assoc r :display (format "$%.2f" (:value r)))))

(defn calculate-aging
  "The allowance an aged schedule calls for, and the expense that follows
   from it once what is already in the allowance is taken off."
  ([rows rates] (calculate-aging rows rates 0))
  ([rows rates existing]
   (let [r (calc/aging rows rates existing)]
     (assoc r :display (format "$%.2f" (:value r))))))

;; ==================== Assertion Definitions ====================
;; Each assertion includes:
;; - Core metadata (code, label, description, level, domain)
;; - Sentence template for natural language rendering
;; - Parameters for user input
;; - Structure mapping to full assertive accounting format

(def available-assertions
  (array-map
   ;; Event domain - applies to all events, not just exchanges
   :event
   [{:code :has-date
     :label "Has Date"
     :description "The date when the event occurred"
     :level 0
     :domain :event
     :parameterized true
     ;; Sentence template: "On [date], SP..."
     :sentence {:fragment "On"
                :pattern [:date]
                :suffix ", SP"
                :position :start}
     ;; Maps to full structure: {:date "2025-01-15"}
     :structure {:date :date}
     :parameters {:date {:type :date
                         :label "Event date"}}}]

   :exchange
   [{:code :has-counterparty
     :label "Has Counterparty"
     :description "Identifies the other party to the transaction"
     :level 0
     :domain :exchange
     :parameterized true
     ;; Sentence: "to/from [name]" - connector varies by context
     :sentence {:fragment nil  ; No verb, just connector + name
                :pattern [:name]
                :connector-provides "to"    ; "provides X to [name]"
                :connector-receives "from"  ; "receives X from [name]"
                :position :after-exchange}
     ;; Maps to: {:has-counterparty "Customer B"}
     :structure {:has-counterparty :name}
     :parameters {:name {:type :text
                         :label "Counterparty name"
                         :optional true}}}

    {:code :provides
     :label "Provides"
     :description "The entity gives something in an exchange"
     :level 0
     :domain :exchange
     :parameterized true
     ;; Sentence: "provides [quantity] [unit/item]"
     :sentence {:fragment "provides"
                :pattern [:quantity :unit-display]
                :position :main-verb}
     ;; Maps to full structure:
     ;; {:provides {:has-quantity 100
     ;;             :is-denominated-in-unit {:is-denominated-in-monetary-unit :USD}}}
     :structure {:provides
                 {:has-quantity :quantity
                  :is-denominated-in-unit :unit-structure}}
     :parameters {:unit {:type :dropdown
                         :label "Unit type"
                         :options unit-type-options}
                  ;; Physical item specifies what kind of goods (appears when unit is physical-unit)
                  ;; Options derived from physical-items single source of truth
                  :physical-item {:type :dropdown
                                  :label "Physical item"
                                  :options :derives-from-physical-items-provides
                                  :conditional {:unit "physical-unit"}}
                  :quantity {:type :number
                             :label "Quantity"
                             :optional true}}}

    {:code :receives
     :label "Receives"
     :description "The entity gets something in an exchange"
     :level 0
     :domain :exchange
     :parameterized true
     ;; Sentence: "receives [quantity] [unit/item]"
     :sentence {:fragment "receives"
                :pattern [:quantity :unit-display]
                :connector-before "and"  ; "provides X and receives Y"
                :position :main-verb}
     ;; Maps to full structure (same pattern as provides)
     :structure {:receives
                 {:has-quantity :quantity
                  :is-denominated-in-unit :unit-structure}}
     :parameters {:unit {:type :dropdown
                         :label "Unit type"
                         :options unit-type-options}
                  ;; Physical item specifies what kind of goods (appears when unit is physical-unit)
                  ;; Options derived from physical-items single source of truth
                  :physical-item {:type :dropdown
                                  :label "Physical item"
                                  :options :derives-from-physical-items-receives
                                  :conditional {:unit "physical-unit"}}
                  :quantity {:type :number
                             :label "Quantity"
                             :optional true}}}]

   :forward-looking
   [{:code :requires
     :label "Requires"
     :description "Creates an obligation for a future event"
     :level 1
     :domain :forward-looking
     :parameterized true
     ;; Sentence: section break, then "which requires [counterparty] to [action] [qty] [unit] by [date]"
     :sentence {:fragment "which requires"
                :pattern [:counterparty "to" :action :quantity :unit-display "by" :due-date]
                :section-break true
                :section-label "This creates an obligation:"
                :position :new-section}
     ;; Contains a nested event - maps to full structure:
     ;; {:requires {:event {:has-identifier "auto-uuid"
     ;;                     :date "2025-02-15"
     ;;                     :provides/:receives {...}}}}
     :contains-event true
     :auto-identifier true
     :nested-assertions #{:provides :receives}  ; What can go in the nested event
     :inherits-counterparty true  ; Auto-fill counterparty from main event
     :structure {:requires
                 {:event
                  {:has-identifier :auto-generated
                   :date :due-date
                   :nested-assertion :action-structure}}}
     :parameters {:action {:type :dropdown
                           :label "Obligated to"
                           ;; Always from the business's side: it provides
                           ;; what it owes and receives what it is owed.
                           :options [{:value "provides" :label "Provide (the business owes this)"}
                                     {:value "receives" :label "Receive (the business is owed this)"}]}
                  :unit {:type :dropdown
                         :label "Unit type"
                         :options unit-type-options}
                  :physical-item {:type :dropdown
                                  :label "Physical item"
                                  :options :derives-from-physical-items-receives
                                  :conditional {:unit "physical-unit"}}
                  :quantity {:type :number
                             :label "Quantity"}
                  :due-date {:type :date
                             :label "Due date"}}}

    {:code :expects
     :label "Expects"
     :description "Records uncertainty about a future event, with how likely it is"
     ;; Level 1 again (2026-12-03). It was 0 while a purchase said what
     ;; the goods were FOR with it; `allows` says that now, and the
     ;; forecast of what goods will sell for is first met in the
     ;; Reporting lesson.
     :level 1
     :domain :forward-looking
     :parameterized true
     ;; Sentence: section break, then "SP expects this with [confidence]% confidence"
     ;;
     ;; Not "fulfillment": an expectation need not be about anyone's
     ;; promise. Three templates assert `expects` with no `requires` at
     ;; all, and the prepaid rule derives a line from `expects` alone.
     ;; What it records is uncertainty, whatever its source.
     :sentence {:fragment "SP expects this with"
                :pattern [:confidence "% confidence"]
                :section-break true
                :section-label "What SP is not sure of:"
                :position :new-section}
     ;; May reference a promise recorded in the same event, via
     ;; fulfills. Optional, and absent when there is no promise:
     ;;   with a requires:  {:expects {:has-confidence-level 0.92
     ;;                                :event {:fulfills "Obligation-..."}}}
     ;;   without one:      {:expects {:has-confidence-level 0.92}}
     ;; A prepaid, a contract sale and a note lent all assert `expects`
     ;; with no `requires` anywhere, so the link cannot be required.
     :references-requires :optional
     :structure {:expects
                 {:has-confidence-level :confidence
                  ;; Only when the event records a promise.
                  :event {:fulfills :linked-requires-id}}}
     ;; Contextual data for informed decision-making
     :show-context true
     :context-fields [:customer-history :industry-average]
     :parameters {:confidence {:type :percentage
                               :label "Confidence"
                               :min 0
                               :max 100
                               :step 5
                               :required true
                               :help "Based on customer history and industry data"}}}

    {:code :allows
     :label "Allows"
     :description "What acquiring this thing makes possible: the transformation it enables"
     ;; Level 0, not 2. Under the business-process sequence the very first
     ;; purchase is the printer, and what makes it equipment rather than
     ;; stock to resell is SP saying what it is for. It pays for itself on
     ;; the next transaction, when the blank shirts it names arrive as
     ;; inventory without anyone saying so.
     :level 0
     :domain :forward-looking
     :parameterized true
     ;; Shape B, deliberately. The research model states the full recipe
     ;; here -- consumption rates per unit created, a capacity limit, the
     ;; maintenance it obliges -- and that is the right shape once cost
     ;; and capacity are the question. It is the wrong shape for a
     ;; student meeting capital for the first time, where the entry it
     ;; produces is a debit to Equipment and a credit to Cash.
     ;;
     ;; Assertive accounting asks for the useful degree of granularity,
     ;; not the maximum. The useful degree here is the pair: what goes
     ;; in, what comes out. That is enough for the thing to read as
     ;; productive -- which is what capital MEANS -- and enough to tell a
     ;; student they cannot produce without it. Rates and restrictions
     ;; are a later assertion on the same event, not a bigger one now.
     :sentence {:fragment "which allows SP to turn"
                :pattern [:consumes-items :creates-item]
                :joiner " into "
                :section-break true
                :section-label "This makes possible:"
                :position :modifier}
     :structure {:allows
                 {:event
                  {:includes
                   {:consumes {:is-denominated-in-unit
                               {:is-denominated-in-physical-unit :consumes-item}}
                    :creates  {:is-denominated-in-unit
                               {:is-denominated-in-physical-unit :creates-item}}}}}}
     ;; The research example's capability consumes a LIST (blank shirt
     ;; and ink); :consumes-items is that list. :consumes-item is read as
     ;; the one-element case wherever the record still carries it.
     :parameters {:consumes-items {:type :multi-dropdown
                                   :label "turns"
                                   :options :derives-from-physical-items-used-up
                                   :help "What this thing takes in -- every input"}
                  :creates-item {:type :dropdown
                                 :label "into"
                                 :options :derives-from-physical-items
                                 :help "What it produces"}}}]

   :transformation
   [;; Input assertions - each captures a specific type of resource consumed
    {:code :consumes-inventory
     :label "Consumes Inventory"
     :description "Uses inventory items (raw materials) in production"
     :level 2
     :domain :transformation
     :parameterized true
     ;; Sentence: "consumes [qty] [item]"
     :sentence {:fragment "consumes"
                :pattern [:quantity :item]
                :connector-before "and"
                :position :transformation-input}
     :structure {:consumes
                 {:has-quantity :quantity
                  :is-denominated-in-unit {:is-denominated-in-physical-unit :item}}}
     :parameters {:item {:type :text
                         :label "Item name"}
                  :quantity {:type :number
                             :label "Quantity"}
                  :unit-cost {:type :currency
                              :label "Unit cost ($)"}}}

    {:code :consumes-supplies
     :label "Consumes Supplies"
     :description "Uses supplies (ink, packaging, indirect materials) in production"
     :level 2
     :domain :transformation
     :parameterized true
     :sentence {:fragment "consumes"
                :pattern [:quantity :item "(supplies)"]
                :connector-before "and"
                :position :transformation-input}
     :structure {:consumes
                 {:has-quantity :quantity
                  :is-denominated-in-unit {:is-denominated-in-physical-unit :item}}}
     :parameters {:item {:type :text
                         :label "Supply type"}
                  :quantity {:type :number
                             :label "Quantity"}
                  :unit-cost {:type :currency
                              :label "Unit cost ($)"}}}

    {:code :consumes-labor
     :label "Consumes Labor"
     :description "Uses labor/effort in production"
     :level 2
     :domain :transformation
     :parameterized true
     ;; Sentence: "consumes [hours] hours of labor"
     :sentence {:fragment "consumes"
                :pattern [:hours "hours of labor"]
                :connector-before "and"
                :position :transformation-input}
     :structure {:consumes
                 [{:has-quantity :hours
                   :is-denominated-in-unit {:is-denominated-in-time-unit :hour}}
                  {:is-denominated-in-unit {:is-denominated-in-effort-unit
                                            :is-denominated-in-employee-commitment}}]}
     :parameters {:hours {:type :number
                          :label "Hours"}
                  :rate {:type :currency
                         :label "Hourly rate ($)"}}}

    {:code :is-allowed-by
     :label "Is Allowed By"
     :description "This event is enabled by a prior capability (equipment purchase enables production)"
     :level 2
     :domain :transformation
     :parameterized true
     ;; Sentence: "enabled by [equipment]"
     :sentence {:fragment "enabled by"
                :pattern [:capacity]
                :section-break true
                :section-label "This is:"
                :position :modifier}
     :structure {:is-allowed-by :capacity}
     ;; What made an event possible can be a machine or a statute. A
     ;; press turns blanks into printed shirts; the UCC is what makes a
     ;; sale of goods an enforceable exchange rather than two people
     ;; handing each other things. Same assertion, same question, two
     ;; kinds of answer -- and a student who has met the first meets the
     ;; second knowing what it is for.
     :parameters {:capacity {:type :dropdown
                             :label "Enabled by"
                             :optional true
                             :options :derives-from-physical-items-equipment}
                  :framework {:type :dropdown
                              :label "Enabling framework"
                              :optional true
                              :options [{:value "ucc" :label "Uniform Commercial Code (sales of goods)"}
                                        {:value "state-business-law" :label "State Business Law (forming an entity)"}
                                        {:value "employment-law" :label "Employment Law (hiring)"}
                                        {:value "gaap" :label "GAAP (financial reporting)"}]}}}

    ;; Output assertion - cost is derived from sum of inputs
    {:code :creates-finished-goods
     :label "Creates Finished Goods"
     :description "Produces finished goods from transformation of inputs"
     :level 2
     :domain :transformation
     :parameterized true
     ;; Sentence: "creates [qty] [item]"
     :sentence {:fragment "creates"
                :pattern [:quantity :item]
                :connector-before "and"
                :position :transformation-output}
     :structure {:creates
                 {:has-quantity :quantity
                  :is-denominated-in-unit {:is-denominated-in-physical-unit :item}}}
     :parameters {:item {:type :text
                         :label "Product name"}
                  :quantity {:type :number
                             :label "Quantity"}}}

    ;; Generic versions for simpler scenarios
    {:code :consumes
     :label "Consumes"
     :description "Uses resources in a transformation"
     :level 2
     :domain :transformation
     :parameterized true
     :sentence {:fragment "consumes"
                :pattern [:quantity :unit-display]
                :connector-before "and"
                :position :transformation-input}
     :structure {:consumes
                 {:has-quantity :quantity
                  :is-denominated-in-unit :unit-structure}}
     :parameters {:unit {:type :dropdown
                         :label "What is consumed"
                         :options [{:value "raw-materials" :label "Raw Materials Inventory"}
                                   {:value "supplies" :label "Raw Materials Inventory"}
                                   {:value "effort" :label "Effort/Labor"}]}
                  :quantity {:type :number
                             :label "Quantity"
                             :optional true}}}

    {:code :creates
     :label "Creates"
     :description "Produces output from a transformation"
     :level 2
     :domain :transformation
     :parameterized true
     :sentence {:fragment "creates"
                :pattern [:quantity :unit-display]
                :connector-before "and"
                :position :transformation-output}
     :structure {:creates
                 {:has-quantity :quantity
                  :is-denominated-in-unit :unit-structure}}
     :parameters {:unit {:type :dropdown
                         :label "What is created"
                         :options [{:value "finished-goods" :label "Finished Goods Inventory"}
                                   {:value "service-output" :label "Service/Deliverable"}
                                   {:value "intellectual-property" :label "Design/IP"}]}
                  :quantity {:type :number
                             :label "Quantity"
                             :optional true}}}]

   :legal-regulatory
   [;; Note: is-allowed-by is now unified in transformation domain (L2 for equipment, L4 for legal)
    ;; When we expand to L4, we'll add legal framework options to the transformation domain assertion

    {:code :is-required-by
     :label "Is Required By"
     :description "Names the law or rule that made this event compulsory"
     :level 4
     :domain :legal-regulatory
     :parameterized true
     ;; Sentence: "required by [framework]". Both of these were
     ;; parameterized with no sentence at all, so a student who selected
     ;; one watched nothing happen.
     :sentence {:fragment "required by"
                :pattern [:framework]
                :section-break true
                :section-label "The law behind this:"
                :position :modifier}
     :structure {:is-required-by :framework}
     :parameters {:framework {:type :dropdown
                              :label "Requiring framework"
                              ;; 2101 offers the two rules its problems use; the
                              ;; rest wait for later courses (:level 99). A zoning
                              ;; permit was not recognizably "industry-specific"
                              ;; (Matt, 2026-10-08) -- the value stays, the words
                              ;; say what it is.
                              :options [{:value "tax-code" :label "Tax Code (IRS/State)"}
                                        {:value "industry-regs" :label "Licenses and permits (city, county, state)"}
                                        {:value "sec-regulations" :label "SEC Regulations" :level 99}
                                        {:value "employment-law" :label "Employment Law (min wage, etc.)" :level 99}
                                        {:value "environmental-regs" :label "Environmental Regulations" :level 99}]}}}

    {:code :is-protected-by
     :label "Is Protected By"
     :description "Names the law that protects what this event created or agreed"
     ;; Not offered in 2101: it never changes a 2101 entry. Intermediate.
     :level 99
     :domain :legal-regulatory
     :parameterized true
     :sentence {:fragment "protected by"
                :pattern [:framework]
                :section-break true
                :section-label "The law behind this:"
                :position :modifier}
     :structure {:is-protected-by :framework}
     :parameters {:framework {:type :dropdown
                              :label "Protective framework"
                              :options [{:value "copyright" :label "Copyright Law"}
                                        {:value "trademark" :label "Trademark Law"}
                                        {:value "patent" :label "Patent Law"}
                                        {:value "contract-law" :label "Contract Law"}
                                        {:value "trade-secret" :label "Trade Secret Law"}]}}}]

   :recognition
   [{:code :reports
     :label "Reports"
     :description "Recognizes a calculated amount to be reported on the financial statements"
     ;; Taught with adjusting entries, the first place a problem asks for
     ;; it. Level 3 held it until that level was folded into Level 0.
     :level 5
     :domain :recognition
     :parameterized true
     ;; Sentence: "SP reports [category] calculated by [basis]"
     :sentence {:fragment "SP reports"
                :pattern [:category "calculated by" :basis]
                :section-break true
                :section-label "Recognition:"
                :position :recognition}
     ;; Maps to: {:reports {:category "revenue" :basis "accrual" ...}}
     ;; Future: may include :collects for calculation assembly
     :structure {:reports
                 {:category :category
                  :basis :basis}}
     :parameters {:category {:type :dropdown
                             :label "Recognition type"
                             :options [{:value "revenue" :label "Revenue"}
                                       {:value "expense" :label "Expense"}
                                       {:value "gain" :label "Gain"}
                                       {:value "loss" :label "Loss"}
                                       {:value "distribution" :label "Distribution (dividends)"}]}
                  :basis {:type :dropdown
                          :label "Calculation method"
                          :options [;; Exchange-based (Level 3)
                                    {:value "cash-received" :label "Equal to cash received"}
                                    {:value "cash-paid" :label "Equal to cash paid"}
                                    {:value "cost-of-goods" :label "Equal to cost of goods provided"}
                                    {:value "service-value" :label "Equal to value of service performed"}
                                    {:value "earned" :label "Performance obligation satisfied"}
                                    ;; Adjusting entries (Level 5+)
                                    {:value "systematic-allocation" :label "Systematic allocation over time (depreciation or amortization)"}
                                    {:value "estimation" :label "Estimation from recorded confidences (bad debt)"}
                                    {:value "aging" :label "Aging of receivables (bad debt)"}
                                    {:value "percent-of-sales" :label "Percent of credit sales (bad debt)"}
                                    {:value "time-based" :label "Passage of time (prepaid expenses)"}
                                    {:value "accrual" :label "Accrual over time (interest)"}
                                    {:value "declared" :label "Declared by board/owners"}]}}}]

   :state-modification
   [{:code :modifies
     :label "Modifies"
     :description "Updates or changes a prior assertion"
     ;; Part of the research vocabulary, but no problem in the course asks
     ;; for it, so it is not offered to students (no level reaches 99).
     :level 99
     :domain :state-modification
     :sentence {:fragment "modifies"
                :pattern [:reference]
                :position :modifier}}

    {:code :fulfills
     :label "Fulfills"
     :description "Satisfies a prior expectation or requirement"
     ;; First asked for by earning an advance, an adjusting entry; taught
     ;; there. It was tagged 4, where no lesson used or taught it.
     :level 5
     :domain :state-modification
     :parameterized true
     ;; Sentence: "fulfilling [requirement]"
     :sentence {:fragment "fulfilling"
                :pattern [:requirement]
                :position :modifier}
     ;; Maps to: {:modifies {:fulfills "requirement-id"}}
     :structure {:modifies {:fulfills :requirement-id}}
     :parameters {:requirement {:type :reference
                                :label "Fulfills requirement"
                                :references :requires}}}]))

;; Create lookup map from assertion codes to labels
(def assertion-labels
  (assertion-code-to-label available-assertions))

;; ==================== Assertion Lookup Helpers ====================

(defn get-assertion-def
  "Get the full assertion definition by code."
  [assertion-code]
  (first
   (for [[_domain assertions] available-assertions
         assertion assertions
         :when (= (:code assertion) assertion-code)]
     assertion)))

(defn get-assertion-sentence
  "Get the sentence template for an assertion."
  [assertion-code]
  (:sentence (get-assertion-def assertion-code)))

;; ==================== Structure Building Helpers ====================

(defn build-unit-structure
  "Build the nested unit structure from flat parameters.
   {:unit 'monetary-unit' :quantity 500} ->
   {:has-quantity 500 :is-denominated-in-unit {:is-denominated-in-monetary-unit :USD}}

   {:unit 'physical-unit' :physical-item 'printed-tshirts' :quantity 10} ->
   {:has-quantity 10 :is-denominated-in-unit {:is-denominated-in-physical-unit :printed-tshirts}}"
  [{:keys [unit physical-item quantity]}]
  (let [unit-key (case unit
                   "monetary-unit" :is-denominated-in-monetary-unit
                   "physical-unit" :is-denominated-in-physical-unit
                   "time-unit" :is-denominated-in-time-unit
                   "effort-unit" :is-denominated-in-effort-unit
                   :is-denominated-in-unit)
        unit-value (case unit
                     "monetary-unit" :USD
                     "physical-unit" (keyword physical-item)
                     "time-unit" :hour
                     "effort-unit" :is-denominated-in-employee-commitment
                     unit)]
    (cond-> {:is-denominated-in-unit {unit-key unit-value}}
      quantity (assoc :has-quantity quantity))))

(defn generate-event-id
  "Generate a unique identifier for a nested event."
  [prefix]
  (str prefix "-" (java.util.UUID/randomUUID)))

(defn build-nested-structure
  "Build the full nested assertive accounting structure from student selections.

   Input: Map of assertion-code -> parameter-map
   {:has-date {:date '2025-01-15'}
    :provides {:unit 'physical-unit' :physical-item 'printed-tshirts' :quantity 10}
    :has-counterparty {:name 'Customer B'}
    :requires {:action 'provides' :unit 'monetary-unit' :quantity 250 :due-date '2025-02-15'}
    :expects {:confidence 95}}

   Output: Full nested structure per assertive accounting format"
  [selections]
  (let [;; Extract the requires identifier if present (for linking expects)
        requires-id (when (:requires selections)
                      (generate-event-id "Obligation"))

        ;; Build each assertion's structure
        build-assertion (fn [[code params]]
                          (case code
                            :has-date
                            {:date (:date params)}

                            :has-counterparty
                            {:has-counterparty (:name params)}

                            :provides
                            {:provides (build-unit-structure params)}

                            :receives
                            {:receives (build-unit-structure params)}

                            :requires
                            (let [action-key (if (= (:action params) "provides")
                                               :provides :receives)]
                              {:requires
                               {:event
                                {:has-identifier requires-id
                                 :date (:due-date params)
                                 action-key (build-unit-structure params)}}})

                            :expects
                            ;; The link is OPTIONAL. An expectation is
                            ;; often about a promise recorded in the same
                            ;; event -- a credit sale expects the payment
                            ;; the customer is required to make -- and
                            ;; then it says so. But an expectation need
                            ;; not be about anyone's promise at all, and
                            ;; where there is none, emitting a `fulfills`
                            ;; pointing at nothing would assert a link
                            ;; that does not exist.
                            {:expects
                             (cond-> {:has-confidence-level (/ (:confidence params 95) 100.0)}
                               requires-id (assoc :event {:fulfills requires-id}))}

                            :consumes
                            {:consumes (build-unit-structure params)}

                            :creates
                            {:creates (build-unit-structure params)}

                            :reports
                            {:reports {:category (:category params)
                                       :basis (:basis params)}}

                            :is-allowed-by
                            {:is-allowed-by (:capacity params)}

                            ;; Default: just return the params
                            {code params}))]

    ;; Merge all assertion structures into one event
    {:event
     (reduce (fn [acc [code params]]
               (merge acc (build-assertion [code params])))
             {}
             selections)}))

;; ==================== Sentence Rendering Helpers ====================

(defn format-unit-display
  "Format a unit for display in a sentence.
   {:unit 'monetary-unit' :quantity 500} -> '$500 Cash'
   {:unit 'physical-unit' :physical-item 'printed-tshirts' :quantity 10} -> '10 Printed T-Shirts'"
  [{:keys [unit physical-item quantity]}]
  (let [item-label (when physical-item
                     (or (get-in physical-items [(keyword physical-item) :label])
                         physical-item))]
    (case unit
      "monetary-unit" (str "$" quantity " Cash")
      "physical-unit" (str quantity " " (or item-label physical-item))
      "time-unit" (str quantity " hours")
      "effort-unit" (str quantity " labor effort")
      (str quantity " " unit))))

(defn format-date-display
  "Format a date for display."
  [date-str]
  (if (and date-str (re-matches #"\d{4}-\d{2}-\d{2}" date-str))
    (let [[year month day] (clojure.string/split date-str #"-")
          months ["January" "February" "March" "April" "May" "June"
                  "July" "August" "September" "October" "November" "December"]
          month-idx (dec (Integer/parseInt month))
          day-num (Integer/parseInt day)]
      (str (nth months month-idx) " " day-num ", " year))
    date-str))

(defn render-sentence
  "Render a natural language sentence from assertion selections.
   Returns a string representation of the transaction."
  [selections]
  (let [parts []

        ;; Date part
        parts (if-let [date-params (:has-date selections)]
                (conj parts (str "On " (format-date-display (:date date-params)) ", SP"))
                parts)

        ;; Provides part
        parts (if-let [provides-params (:provides selections)]
                (conj parts (str "provides " (format-unit-display provides-params)))
                parts)

        ;; Counterparty (after provides)
        parts (if (and (:provides selections) (:has-counterparty selections))
                (conj parts (str "to " (:name (:has-counterparty selections))))
                parts)

        ;; Receives part
        parts (if-let [receives-params (:receives selections)]
                (conj parts (str "and receives " (format-unit-display receives-params)))
                parts)

        ;; Counterparty (after receives, if no provides)
        parts (if (and (not (:provides selections)) (:receives selections) (:has-counterparty selections))
                (conj parts (str "from " (:name (:has-counterparty selections))))
                parts)

        ;; Consumes part
        parts (if-let [consumes-params (:consumes selections)]
                (conj parts (str "consumes " (format-unit-display consumes-params)))
                parts)

        ;; Creates part
        parts (if-let [creates-params (:creates selections)]
                (conj parts (str "and creates " (format-unit-display creates-params)))
                parts)

        ;; Is-allowed-by part
        parts (if-let [allowed-params (:is-allowed-by selections)]
                (conj parts (str "(enabled by " (:capacity allowed-params) ")"))
                parts)

        ;; Requires part (new section)
        parts (if-let [requires-params (:requires selections)]
                (let [counterparty (or (get-in selections [:has-counterparty :name]) "the counterparty")
                      action-verb (if (= (:action requires-params) "provides") "provide" "receive")]
                  (-> parts
                      (conj ".")
                      (conj (str "\nThis creates an obligation: " counterparty
                                 " must " action-verb " "
                                 (format-unit-display requires-params)
                                 " by " (format-date-display (:due-date requires-params))))))
                parts)

        ;; Expects part (new section)
        parts (if-let [expects-params (:expects selections)]
                (conj parts (str "\nSP expects fulfillment with " (:confidence expects-params) "% confidence."))
                parts)

        ;; Reports part (new section)
        parts (if-let [reports-params (:reports selections)]
                (conj parts (str "\nSP reports " (:category reports-params)
                                 " calculated by " (:basis reports-params) "."))
                parts)]

    (clojure.string/join " " (remove nil? parts))))

;; ==================== Customer Context Generation ====================
;; For expects confidence decisions, we generate contextual data

(defn generate-customer-context
  "Generate customer history and industry context for confidence decisions.
   Used when students need to set confidence levels on receivables."
  [customer-name]
  (let [;; Random but consistent-feeling data
        total-orders (+ 10 (rand-int 30))
        on-time-payments (- total-orders (rand-int (max 1 (int (/ total-orders 5)))))
        historical-rate (int (* 100 (/ on-time-payments total-orders)))
        industry-avg (+ 75 (rand-int 20))  ; 75-95%
        days-outstanding (rand-int 60)]
    {:customer-name customer-name
     :total-orders total-orders
     :on-time-payments on-time-payments
     :historical-rate historical-rate
     :industry-average industry-avg
     :days-outstanding days-outstanding
     :display-text (str customer-name " has paid on time for "
                        on-time-payments " of " total-orders
                        " previous orders (" historical-rate "% historical rate). "
                        "Industry average for similar customers is " industry-avg "%.")}))

;; Available accounts for journal entry construction, organized by level and type
(def accounts-by-level
  "Accounts available at each level for JE construction problems.
   Progressively unlocks more complex accounts as students advance."
  {0 {:asset ["Cash" "Raw Materials Inventory" "Equipment" "Prepaid Expense"]
      :liability ["Accounts Payable"]
      :revenue ["Sales Revenue" "Revenue"]
      :expense ["Cost of Goods Sold" "Expense"]}

   1 {:asset ["Cash" "Accounts Receivable" "Raw Materials Inventory" "Equipment" "Prepaid Expense"]
      :liability ["Accounts Payable" "Notes Payable"]
      :revenue ["Sales Revenue" "Revenue"]
      :expense ["Cost of Goods Sold" "Expense"]}

   2 {:asset ["Cash" "Accounts Receivable" "Raw Materials Inventory" "Finished Goods Inventory"
              "Finished Goods Inventory" "Merchandise Inventory" "Equipment" "Prepaid Expense"]
      :liability ["Accounts Payable" "Notes Payable" "Wages Payable"]
      :revenue ["Sales Revenue" "Revenue" "Service Revenue"]
      :expense ["Cost of Goods Sold" "Expense" "Wage Expense"]}

   3 {:asset ["Cash" "Accounts Receivable" "Raw Materials Inventory" "Finished Goods Inventory"
              "Finished Goods Inventory" "Merchandise Inventory" "Equipment" "Prepaid Expense"]
      :liability ["Accounts Payable" "Notes Payable" "Wages Payable" "Unearned Revenue"]
      :revenue ["Sales Revenue" "Revenue" "Service Revenue"]
      :expense ["Cost of Goods Sold" "Expense" "Wage Expense"]}

   4 {:asset ["Cash" "Accounts Receivable" "Raw Materials Inventory" "Finished Goods Inventory"
              "Finished Goods Inventory" "Merchandise Inventory" "Equipment" "Prepaid Expense" "Design Asset" "Intangible Asset"]
      :liability ["Accounts Payable" "Notes Payable" "Wages Payable" "Unearned Revenue"]
      :revenue ["Sales Revenue" "Revenue" "Service Revenue"]
      :expense ["Cost of Goods Sold" "Expense" "Wage Expense" "Income Tax Expense" "Licenses Expense"
                "Reporting Expense" "Organization Costs"]}

   5 {:asset ["Cash" "Accounts Receivable" "Raw Materials Inventory" "Finished Goods Inventory"
              "Finished Goods Inventory" "Merchandise Inventory" "Equipment" "Prepaid Expense" "Prepaid Insurance"
              "Design Asset" "Intangible Asset"]
      :contra-asset ["Accumulated Depreciation" "Allowance for Doubtful Accounts"]
      :liability ["Accounts Payable" "Notes Payable" "Wages Payable" "Interest Payable"
                  "Unearned Revenue"]
      :revenue ["Sales Revenue" "Revenue" "Service Revenue"]
      :expense ["Cost of Goods Sold" "Expense" "Wage Expense" "Wages Expense"
                "Depreciation Expense" "Bad Debt Expense" "Interest Expense" "Insurance Expense"
                "Income Tax Expense" "Licenses Expense" "Reporting Expense"]}

   6 {:asset ["Cash" "Accounts Receivable" "Raw Materials Inventory" "Finished Goods Inventory"
              "Finished Goods Inventory" "Merchandise Inventory" "Equipment" "Prepaid Expense" "Prepaid Insurance"
              "Design Asset" "Intangible Asset"]
      :contra-asset ["Accumulated Depreciation" "Allowance for Doubtful Accounts"]
      :liability ["Accounts Payable" "Notes Payable" "Wages Payable" "Interest Payable"
                  "Dividends Payable" "Unearned Revenue"]
      :equity ["Common Stock" "Retained Earnings" "Owner's Drawing"]
      :revenue ["Sales Revenue" "Revenue" "Service Revenue"]
      :expense ["Cost of Goods Sold" "Expense" "Wage Expense" "Wages Expense"
                "Depreciation Expense" "Bad Debt Expense" "Interest Expense" "Insurance Expense"
                "Income Tax Expense" "Licenses Expense" "Reporting Expense"]}

   ;; The capstone reviews everything, so it sees everything.
   8 {:asset ["Cash" "Accounts Receivable" "Notes Receivable" "Interest Receivable"
              "Raw Materials Inventory" "Finished Goods Inventory"
              "Equipment" "Prepaid Expense" "Prepaid Insurance" "Design Asset" "Intangible Asset"]
      :contra-asset ["Accumulated Depreciation" "Allowance for Doubtful Accounts"]
      :liability ["Accounts Payable" "Notes Payable" "Wages Payable" "Interest Payable"
                  "Dividends Payable" "Unearned Revenue"]
      :equity ["Common Stock" "Retained Earnings" "Owner's Drawing"]
      :revenue ["Sales Revenue" "Revenue" "Service Revenue" "Interest Revenue"]
      :expense ["Cost of Goods Sold" "Expense" "Wage Expense" "Wages Expense"
                "Depreciation Expense" "Bad Debt Expense" "Interest Expense" "Insurance Expense"
                "Income Tax Expense" "Licenses Expense" "Reporting Expense" "Organization Costs"]}

   7 {:asset ["Cash" "Accounts Receivable" "Notes Receivable" "Interest Receivable"
              "Raw Materials Inventory" "Finished Goods Inventory" "Finished Goods Inventory"
              "Equipment" "Prepaid Expense" "Prepaid Insurance" "Design Asset" "Intangible Asset"]
      :contra-asset ["Accumulated Depreciation" "Allowance for Doubtful Accounts"]
      :liability ["Accounts Payable" "Notes Payable" "Wages Payable" "Interest Payable"
                  "Dividends Payable" "Unearned Revenue"]
      :equity ["Common Stock" "Retained Earnings" "Owner's Drawing"]
      :revenue ["Sales Revenue" "Revenue" "Service Revenue" "Interest Revenue"]
      :expense ["Cost of Goods Sold" "Expense" "Wage Expense" "Wages Expense"
                "Depreciation Expense" "Bad Debt Expense" "Interest Expense" "Insurance Expense"
                "Income Tax Expense" "Licenses Expense" "Reporting Expense"]}})

(defn get-accounts-for-level
  "Returns all accounts available at the specified level."
  [level]
  (get accounts-by-level level (get accounts-by-level 0)))

;; Distance calculation weights for classification matching
(def distance-weights
  "Weights used to calculate distance between student assertions and classifications.
   Higher weights = more severe penalty."
  {:missing-assertion 1.0      ;; Missing a required assertion
   :prohibited-assertion 2.0    ;; Including a prohibited assertion (serious error)
   :unrequired-assertion 0.5    ;; Including extra assertions not required
   :parameter-mismatch 1.5      ;; Wrong parameter value (e.g., wrong unit type)
   ;; A parameter left empty is not the same error as a parameter filled
   ;; in wrongly, and it is a smaller one than never making the assertion
   ;; at all. A credit sale with every assertion right and no figure on
   ;; the confidence used to be scored further from a credit sale than
   ;; from a contract sale the student had said nothing about -- so the
   ;; feedback named contract law at someone who had the sale right and
   ;; had left one box blank.
   :parameter-blank 0.75})

;; Template builder functions to reduce repetition in classification definitions

(defn fulfills-requirement-met?
  "Does this event's `fulfills` name a promise the record holds open, of a
   kind this classification settles?

   Paying a dividend is paying THE dividend the board declared; a payment
   that names no promise, or names the loan, is a different transaction
   however much cash moved. The record is the only place that can say
   which promises are open, so, like a position, this is a property of
   the paragraph. A standalone problem has no paragraph and is not
   assessed on it."
  [assertions-map kinds context]
  (or (:standalone? context)
      (let [id (chain/kept-promise assertions-map)]
        (boolean (and id (some #(and (= id (:id %)) (contains? kinds (:kind %)))
                               (chain/promises (:events context))))))))

(defn source-requirement-met?
  "Does this report's :source name an event of a kind this classification
   is about -- a prepayment to use up, a long-lived asset to depreciate?
   A standalone problem has no record and is not assessed on it."
  [assertions-map kinds context]
  (or (:standalone? context)
      (let [id (some-> (get-in assertions-map [:reports :source]) name not-empty)
            events (:events context)]
        (boolean
          (and id
               (or (and (contains? kinds :prepaid)
                        (some #(= id (chain/promise-event-id (:id %))) (chain/promises-of events :prepaid)))
                   (and (contains? kinds :capital)
                        (some #(= id (:id %)) (chain/capital-assets events)))))))))

(defn figure-requirement-met?
  "Is the figure on a report this period's share of the event it
   selects? The record determines it, so it is checked exactly. A
   standalone problem has no record and is not assessed on it."
  [assertions-map context]
  (or (:standalone? context)
      (let [amount   (let [a (get-in assertions-map [:reports :amount])]
                       (cond (number? a) (double a)
                             (string? a) (try (Double/parseDouble a) (catch Exception _ nil))))
            expected (:value (je-derive/share-of-source (:reports assertions-map)
                                                        {:events (:events context) :current assertions-map}))]
        (boolean (and amount expected (< (Math/abs (- amount (double expected))) 0.005))))))

;; ==================== Designs and their varieties ====================
;; A design allows printing ITS variety; each variety is its own good
;; (chain/item-id). Problems name the design and students select it, as
;; they select a batch (Matt, 2026-10-08; DESIGNS-AND-VARIETIES.org).

(def design-names
  "Designs a problem can name, as [variety-id name]."
  [["night-owl" "Night Owl"] ["mountain-sunrise" "Mountain Sunrise"]
   ["neon-tiger" "Neon Tiger"] ["lunar-moth" "Lunar Moth"] ["desert-bloom" "Desert Bloom"]])

(defn variety-allowed?
  "Is what this event prints allowed by what it cites? A variety needs the
   design whose `allows` makes it, named in `is-allowed-by`; a design
   named there must be the one for the variety printed. Plain printed
   shirts cite no design. A standalone problem has no record and is not
   assessed on it."
  [assertions-map context]
  (or (:standalone? context)
      (let [flows   (let [v (:creates assertions-map)] (cond (nil? v) [] (sequential? v) v :else [v]))
            printed (set (keep #(some-> (:variety %) name not-empty) flows))
            cap     (get-in assertions-map [:is-allowed-by :capacity])
            cited   (set (map name (if (sequential? cap) cap (when cap [cap]))))
            allowed (set (for [e (:events context)
                               :when (contains? cited (some-> (:has-identifier e) name))
                               :let [v (get-in e [:allows :creates-variety])]
                               :when v]
                           (name v)))]
        (= printed allowed))))

(defn cash-exchange
  "Template for cash exchange transactions (simultaneous exchange, no future obligation).
   entity-provides and entity-receives can be :cash or :goods/:services
   physical-item specifies the specific item (e.g., 'blank-tshirts', 't-shirt-printer')"
  [description journal-entry & {:keys [provides-unit provides-item receives-unit physical-item
                                       note examples level requires-position permits also-required
                                       also-params]
                                 :or {level 0, permits #{}, also-required #{}, also-params {}}}]
  (let [base {:required (clojure.set/union #{:has-date :provides :receives :has-counterparty}
                                           also-required)
              ;; A cash exchange settles now, so it carries no obligation
              ;; or expectation -- but it may well say what the thing
              ;; acquired is FOR. That is not a future event; it is what
              ;; makes a printer equipment rather than stock to resell,
              ;; and without it the record does not say which. Callers
              ;; that need it pass :permits #{:allows}.
              :prohibited (clojure.set/difference #{:requires :expects :allows} permits)
              :optional permits
              :description description
              :journal-entry journal-entry
              :level level}
        params (merge {}
                     (when provides-unit
                       {:provides (merge {:unit provides-unit}
                                        (when provides-item {:physical-item provides-item}))})
                     (when receives-unit
                       {:receives (merge {:unit receives-unit}
                                        (when physical-item {:physical-item physical-item}))})
                     also-params)]
    (cond-> base
      (seq params) (assoc :required-parameters params)
      requires-position (assoc :requires-position requires-position)
      note (assoc :note note)
      examples (assoc :examples examples))))

(defn credit-transaction
  "Template for credit transactions (receive/provide now, obligation/expectation for future).
   future-assertion is either :requires (obligation) or :expects (expectation)
   physical-item specifies the specific item being received (e.g., 'blank-tshirts', 't-shirt-printer')"
  [description journal-entry future-assertion & {:keys [present-action present-unit
                                                         future-action future-unit
                                                         physical-item provides-item note examples level]
                                                  :or {level 1}}]
  (let [present-assertion (if (= present-action :provides) :provides :receives)
        base {:required #{:has-date present-assertion :has-counterparty future-assertion}
              :prohibited #{}
              :description description
              :journal-entry journal-entry
              :level level}
        params (merge {}
                     (when present-unit
                       {present-assertion (merge {:unit present-unit}
                                                 (when (and (= present-action :receives) physical-item)
                                                   {:physical-item physical-item})
                                                 (when (and (= present-action :provides) provides-item)
                                                   {:physical-item provides-item}))})
                     (when (and future-action future-unit)
                       {future-assertion {:action future-action :unit future-unit}}))]
    (cond-> base
      (seq params) (assoc :required-parameters params)
      note (assoc :note note)
      examples (assoc :examples examples))))

;; Classification rules - using research assertions
(def classifications
  {;; ==================== Level 0: Sales with Recognition ====================
   ;; Taught and served at Level 0 (Level 3, where this sat, is gone).
   ;; Revenue and its cost emerge from the exchange; no `reports` needed.

   :cash-sale
   {:required #{:has-date :provides :receives :has-counterparty}
    ;; The forecast the sale fulfills, stated where its batch is named
    ;; (the capstone, 2026-12-04). It adds no line.
    :optional #{:fulfills}
    :prohibited #{:requires :expects}
    :required-parameters {:provides {:unit "physical-unit"}
                          :receives {:unit "monetary-unit"}}
    ;; A sale is of finished goods -- printed shirts for a printer, blank
    ;; ones for a shop that sells blanks on. The chain says which.
    :requires-position {:provides :finished-goods}
    :description "Cash sale with revenue and cost recognition"
    :journal-entry [{:debit "Cash" :credit "Sales Revenue" :entry-label "Revenue Recognition"}
                    {:debit "Cost of Goods Sold" :credit "Finished Goods Inventory" :entry-label "Cost Recognition"}]
    :note "When the business provides goods and receives cash, revenue is recognized. Revenue emerges from the assertion pattern — providing physical goods in exchange for monetary units with a counterparty."
    :examples ["SP sells printed t-shirts for cash, recognizing revenue and COGS"]
    :level 0}

   :cash-inventory-purchase
   (cash-exchange
     "Cash purchase of raw materials (provide cash, receive materials for production)"
     [{:debit "Raw Materials Inventory" :credit "Cash"}]
     :note "The business provided cash and received materials, and said what having them allows: using them up to make something. That is what makes them Raw Materials Inventory, an input. The same goods held to sell on as they are would be Merchandise Inventory."
     ;; What the goods are FOR, said by the buyer as they buy. Until
     ;; 2026-09-19 this was left to the press's `allows`, in a different
     ;; event, or to the first sale -- so a shop's first crate of shirts
     ;; had no position at all until one was sold. The intent is a fact
     ;; about the purchase and the purchaser is the one who holds it.
     ;; Since 2026-12-03 the purpose is an `allows`, not an `expects`:
     ;; having the goods allows using them up, and that capacity is what
     ;; the account names. A forecast (`expects`) may sit beside it.
     :permits #{:allows :expects}
     :also-required #{:allows}
     :also-params {:allows {:action "consumes" :creates-item :any}}
     :provides-unit "monetary-unit"
     :receives-unit "physical-unit"
     ;; What makes this inventory is that SP holds a capacity which
     ;; consumes the thing. That fact lives in earlier events, not here --
     ;; classification is a property of the paragraph, not the sentence.
     :requires-position {:receives :raw-materials}
     ;; physical-item will be specified in templates (blank-tshirts, ink-cartridges)
     ;; The account mapping will determine Raw Materials Inventory from the physical-item
     :examples ["SP purchases blank t-shirts for cash"
                "SP purchases ink cartridges for cash"])

   :cash-equipment-purchase
   (cash-exchange
     "Cash purchase of equipment (provide cash, receive productive asset)"
     [{:debit "Equipment" :credit "Cash"}]
     :note "The business provided cash and received a machine, and said what the machine allows: a transformation it makes possible without being used up by it. That capacity is what makes the purchase Equipment, an asset held for use. Without allows the record could not tell a printer bought to print on from a printer bought to sell."
     :provides-unit "monetary-unit"
     :receives-unit "physical-unit"
     :physical-item "t-shirt-printer"
     ;; What makes this equipment is that SP said what the printer is
     ;; for. A printer bought by a machine reseller is inventory, and it
     ;; is the same printer -- only the record separates them.
     ;; Required, not optional: without it the record does not say this
     ;; is equipment, and we should not pretend otherwise.
     :permits #{:allows}
     :also-required #{:allows}
     :requires-position {:receives :capital}
     :examples ["SP purchases t-shirt printer for $3,000 cash, and says it turns blank shirts into printed ones"])

   :design-purchase
   (cash-exchange
     "Cash purchase of a design (provide cash, receive an intangible asset)"
     [{:debit "Design (Intangible Asset)" :credit "Cash"}]
     :note "The business provided cash and received a design, and said what the design allows. Held for use and not used up by it, the design is capital, like a printer. What separates it from equipment is what the record says it is denominated in: intellectual property, a right with no physical substance. That is what makes it an intangible asset."
     :provides-unit "monetary-unit"
     ;; Intellectual property, not a physical unit. A design is an asset
     ;; for the same reason a printer is -- the record says what it is
     ;; for, and it is not used up by that use -- and it is an INTANGIBLE
     ;; one for the only reason 2101 gives: no physical substance. That
     ;; is what this denomination asserts, and it is why the entry can
     ;; tell a design from a press when their `allows` are identical.
     :receives-unit "intellectual-property"
     :physical-item "logo-design"
     ;; What the design allows -- printing ITS variety -- is required,
     ;; as on the printer: the capacity is what makes it an asset, and
     ;; the problem names which design it is (Matt, 2026-10-08).
     :also-required #{:allows}
     :also-params {:receives {:unit "intellectual-property" :physical-item "logo-design" :variety :any}
                   :allows {:creates-variety :any}}
     :level 3
     :permits #{:allows}
     :also-required #{:allows}
     :requires-position {:receives :capital}
     :examples ["SP pays a designer $400 for a logo it will print on shirts, and says so"])

   :service-purchase
   (cash-exchange
     "Cash purchase of a service (provide cash, receive work done -- an expense)"
     [{:debit "Services Expense" :credit "Cash"}]
     :note "The business provided cash and received a service: work done for it, used up as it was done. Nothing is left to hold afterward, so there is no asset to carry; what the work cost is an expense of the period."
     :provides-unit "monetary-unit"
     :receives-unit "service-unit"
     :examples ["SP pays $60 to have the printer serviced"])

   :merchandise-purchase
   (cash-exchange
     "Cash purchase of goods to sell on (provide cash, receive merchandise for sale)"
     [{:debit "Merchandise Inventory" :credit "Cash"}]
     :note "The business provided cash and received goods, and said what having them allows: selling them on as they are. That is what makes them Merchandise Inventory, stock waiting for a buyer. The same goods held to use up making something would be Raw Materials Inventory."
     ;; And here the purpose is the whole difference. Same shirts, same
     ;; money, same vendor as the purchase above; what separates
     ;; merchandise from raw materials is what the buyer says they are
     ;; for, and nothing else in the event does.
     :permits #{:allows :expects}
     :also-required #{:allows}
     :also-params {:allows {:action "provides"}}
     :provides-unit "monetary-unit"
     :receives-unit "physical-unit"
     ;; The same blank shirts a printer holds as raw materials: what makes
     ;; them merchandise is that this business sells them as they are.
     :requires-position {:receives :finished-goods}
     :examples ["A shop that sells blank shirts on buys 100 of them for $300"])

   :inventory-purchase-on-credit
   ;; Two forward-looking assertions doing different jobs: `requires` is
   ;; the promise to pay, `expects` is what the goods are for. Buying on
   ;; credit does not change what you bought them for.
   {:required #{:has-date :receives :has-counterparty :requires :allows}
    :optional #{:expects}
    :prohibited #{:provides}
    :required-parameters {:receives {:unit "physical-unit"}
                          ;; physical-item will be specified in templates (blank-tshirts, ink-cartridges)
                          :requires {:action "provides" :unit "monetary-unit"}
                          ;; Having them allows putting them through the
                          ;; press, and the student says what comes out.
                          :allows {:action "consumes" :creates-item :any}}
    ;; Materials because the chain says they are an input; a shop that
    ;; sells them on is buying merchandise, below.
    :requires-position {:receives :raw-materials}
    :description "Credit purchase of raw materials (receive materials now, obligation to pay later)"
    :journal-entry [{:debit "Raw Materials Inventory" :credit "Accounts Payable"}]
    :note "A credit purchase creates an obligation: the business receives materials immediately and is legally required to provide cash by a due date. A probability on the business's own promise (expects) is the business's to record or not."
    :examples ["SP receives blank t-shirts, must pay vendor $500 in 60 days"
               "SP receives ink cartridges, must pay vendor $125 in 30 days"]
    :level 1}

   :merchandise-purchase-on-credit
   {:required #{:has-date :receives :has-counterparty :requires :allows}
    :optional #{:expects}
    :prohibited #{:provides}
    :required-parameters {:receives {:unit "physical-unit"}
                          :requires {:action "provides" :unit "monetary-unit"}
                          ;; Having them allows selling them as they stand.
                          :allows {:action "provides"}}
    :requires-position {:receives :finished-goods}
    :description "Credit purchase of goods to sell on (receive merchandise now, obligation to pay later)"
    :journal-entry [{:debit "Merchandise Inventory" :credit "Accounts Payable"}]
    :note "The same shirts a printer holds as materials; what makes them merchandise is that this business sells them as they are."
    :examples ["A shop that sells blank shirts on takes 200 of them on 30-day credit"]
    :level 1}

   :equipment-purchase-on-credit
   ;; Same as the cash purchase: the printer is equipment because the
   ;; record says what it is for. A student who learned that on the
   ;; cash version and applied it here was marked wrong without a word.
   {:required #{:has-date :receives :has-counterparty :requires :allows}
    ;; The business's own promise. A probability on it is the business's
    ;; to record or not -- we teach no policy -- so `expects` is welcome;
    ;; the entry is the same either way.
    :optional #{:allows :expects}
    :prohibited #{:provides}
    :required-parameters {:receives {:unit "physical-unit" :physical-item "t-shirt-printer"}
                          :requires {:action "provides" :unit "monetary-unit"}}
    :description "Credit purchase of equipment (receive equipment now, obligation to pay later)"
    :journal-entry [{:debit "Equipment" :credit "Accounts Payable"}]
    :note "A credit purchase of equipment creates an obligation: the business receives the equipment immediately and is legally required to provide cash by a due date."
    :examples ["SP receives t-shirt printer, must pay $3,000 in 60 days"]
    :level 1}

   :sale-on-credit
   {:required #{:has-date :provides :has-counterparty :requires :expects}
    ;; The forecast the sale fulfills; see :cash-sale.
    :optional #{:fulfills}
    :prohibited #{:receives}
    :required-parameters {:provides {:unit "physical-unit"}
                          ;; The business is to RECEIVE the money: provides and
                          ;; receives are always its own actions.
                          :requires {:action "receives" :unit "monetary-unit"}
                          :expects {:confidence :any}}  ; Student must provide confidence
    :description "Credit sale: provide goods, customer obligated to pay, assess collection probability"
    :journal-entry [{:debit "Accounts Receivable" :credit "Sales Revenue" :entry-label "Revenue Recognition"}
                    {:debit "Cost of Goods Sold" :credit "Finished Goods Inventory" :entry-label "Cost Recognition"}]
    :note "A credit sale creates two things: (1) a legal obligation requiring the customer to pay, and (2) an expectation about whether they will actually pay, with a confidence level. Revenue emerges from the assertion pattern — providing goods in exchange for a payment obligation."
    :examples ["SP provides printed t-shirts on credit, customer must pay $250 in 30 days, 92% confident they will pay"]
    :level 1}

   :deferred-revenue
   {:required #{:has-date :receives :has-counterparty :requires}
    ;; The business's own promise. A probability on it is the business's
    ;; to record or not -- we teach no policy -- so `expects` is welcome;
    ;; the entry is the same either way.
    :optional #{:expects}
    :prohibited #{:provides}
    :required-parameters {:receives {:unit "monetary-unit"}
                          :requires {:action "provides" :unit "physical-unit"}}
    :description "Deferred revenue (receive payment now, obligation to provide goods later)"
    :journal-entry [{:debit "Cash" :credit "Unearned Revenue"}]
    :note "Deferred revenue creates an obligation: the business receives cash immediately and is legally required to provide goods/services by a due date. This is a liability because the business owes performance, not cash."
    :examples ["SP receives $10,000 advance payment, must deliver custom t-shirts in 60 days"
               "SP receives prepayment for 6-month service contract"]
    :level 1}

   :prepaid-expense
   {:required #{:has-date :provides :has-counterparty :requires :expects}
    :prohibited #{:receives}
    :required-parameters {:provides {:unit "monetary-unit"}
                          ;; The vendor IS bound to deliver -- money has
                          ;; changed hands against a contract -- and a
                          ;; promise is recorded whenever one is made,
                          ;; whichever way it runs. `requires` was optional
                          ;; here, which made the one case where SP pays
                          ;; first an exception to that rule for no reason.
                          :requires {:action "receives" :unit #{"physical-unit" "service-unit"}}
                          ;; And `expects` beside it, because delivering is
                          ;; the vendor's doing and not SP's.
                          ;; What is prepaid is usually a service (rent,
                          ;; insurance, maintenance); goods on order count too.
                          :expects {:action "receives" :unit #{"physical-unit" "service-unit"}}}
    :description "Prepaid expense (provide payment now, expect to receive goods/services later)"
    :journal-entry [{:debit "Prepaid Expense" :credit "Cash"}]
    :note "A prepaid expense is an asset representing the business's expectation of receiving future benefits. The business provides cash now and expects to receive services/goods over time. Unlike credit sales, confidence is typically high since vendors are contractually bound."
    :examples ["SP pays $6,000 for 12-month insurance coverage"
               "SP prepays $3,000 for rent covering next 3 months"]
    :level 1}

   ;; ==================== Level 2: Transformation Events ====================
   ;; Key insight: Transformations have NO counterparty - they are internal processes

   ;; Comprehensive production using detailed input assertions
   :production-full
   {:required #{:consumes-inventory :consumes-supplies :consumes-labor :is-allowed-by :creates-finished-goods}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Full production: inventory + supplies + labor → finished goods"
    :journal-entry :derived  ;; Special marker - JE is calculated from assertion values
    :note "Complete production transformation. Journal entry is derived from costs:
           DR Finished Goods (total cost)
              CR Raw Materials Inventory (inventory cost)
              CR Supplies (supplies cost)
              CR Wages Payable (labor cost)"
    :examples ["SP transforms blank t-shirts + ink + labor into printed t-shirts"]
    :level 2}

   ;; Production with just inventory and labor (no supplies)
   :production-inventory-labor
   {:required #{:consumes-inventory :consumes-labor :is-allowed-by :creates-finished-goods}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Production: inventory + labor → finished goods"
    :journal-entry :derived
    :note "Production using raw materials and labor. Supplies consumed separately if any."
    :examples ["SP uses blank t-shirts and labor to create printed t-shirts"]
    :level 2}

   ;; Simpler classifications using generic assertions (for backward compatibility)
   :production-direct
   {:required #{:consumes :creates :is-allowed-by}
    :required-parameters {:consumes {:unit "physical-unit"}
                          :creates {:unit "physical-unit"}
                          ;; Points at what allowed it -- the printer event,
                          ;; or the printer -- and must be supplied.
                          :is-allowed-by {:capacity :any}}
    ;; Printing a design's variety rests on the design as well as the
    ;; printer, and the record says which design makes which variety.
    :checks-variety? true
    ;; What the business means to do with what it made -- sell it -- is
    ;; true and welcome, as in the paper's SP example; it is not taught
    ;; here and changes nothing on the entry (Matt, 2026-10-08).
    :optional #{:expects}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Direct production: Raw materials → Finished Goods (enabled by equipment)"
    :journal-entry [{:debit "Finished Goods Inventory" :credit "Raw Materials Inventory"}]
    :note "Nobody was on the other side: the business used up its own materials and made its own goods. What it consumed leaves Raw Materials Inventory at cost, and what it created enters Finished Goods Inventory at that same cost. is-allowed-by points back at the equipment that made the transformation possible, which is where the record says the business could do this at all."
    :examples ["SP uses t-shirt printer to convert blank shirts to printed shirts"
               "SP uses equipment to transform raw materials into finished goods"]
    :level 2}

   :production-with-labor
   {:required #{:consumes :creates}
    :required-parameters {:consumes {:unit "effort-unit"}
                          :creates {:unit "physical-unit"}}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Labor applied to production"
    :journal-entry [{:debit "Finished Goods Inventory" :credit "Wages Payable"}]
    :note "Recording labor effort consumed in production process."
    :examples ["SP's workers spend time printing t-shirts"
               "Production staff applies effort to manufacturing"]
    :level 2}

   :service-delivery
   {:required #{:consumes :creates}
    :required-parameters {:consumes {:unit "effort-unit"}
                          :creates {:unit "service-output"}}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Service creation through effort"
    :journal-entry [{:debit "Service Cost" :credit "Wages Payable"}]
    :note "Converting labor effort into service deliverables."
    :examples ["SP's designer creates custom artwork"
               "SP provides consulting services"]
    :level 2}

   ;; Made in-house, a design is expensed: GAAP does not capitalize an
   ;; internally created intangible. What the business pays for the
   ;; designer's hours is Wage Expense, and the design itself is recorded
   ;; -- created, owned -- with no line. Bought, the same design is an
   ;; asset (:design-purchase). Revised 2026-09-29; it used to capitalize.
   :design-creation
   {:required #{:has-date :has-counterparty :receives :provides :creates :allows}
    :required-parameters {:receives {:unit "effort-unit"}
                          :provides {:unit "monetary-unit"}
                          :creates {:unit "intellectual-property" :variety :any}
                          :allows {:creates-variety :any}}
    ;; What the design lets the business do -- print it -- is the same
    ;; capacity however the design was got, so it is required here as on
    ;; a bought design. Only the entry differs: GAAP carries the bought
    ;; one and expenses the wages behind the made one (Matt, 2026-10-08;
    ;; see DESIGNS-AND-VARIETIES.org).
    :prohibited #{:requires :expects :consumes}
    :description "Creating a design in-house, paying the designer for the work"
    :journal-entry [{:debit "Wage Expense" :credit "Cash"}]
    :note "The design is recorded as created and owned, but GAAP does not carry an internally created design as an asset: the wages it took are an expense."
    :examples ["SP's designer creates new t-shirt design"
               "SP develops proprietary printing technique"]
    :level 2}

   :supplies-consumption
   {:required #{:consumes :creates}
    :required-parameters {:consumes {:unit "physical-unit"}
                          :creates {:unit "physical-unit"}}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Supplies consumed in production"
    :journal-entry [{:debit "Finished Goods Inventory" :credit "Raw Materials Inventory"}]
    :note "Indirect materials (ink, packaging) consumed during production."
    :examples ["SP uses ink to print designs on t-shirts"
               "SP consumes packaging materials"]
    :level 2}

   ;; Legacy/simple production (for backward compatibility)
   :production
   {:required #{:consumes :creates}
    :prohibited #{:has-counterparty}
    :description "Internal transformation (consume inputs, create outputs)"
    :journal-entry [{:debit "Finished Goods Inventory" :credit "Raw Materials Inventory"}]
    :examples ["SP consumes blank t-shirt and ink to create printed t-shirt"]
    :level 2}

   :expense-recognition
   {:required #{:consumes :provides}
    :prohibited #{:creates :receives}
    :description "Consume benefits in operations with payment"
    :journal-entry [{:debit "Expense" :credit "Cash/Payable"}]
    :examples ["SP consumes utilities to operate the business"]}

   :capability-acquisition
   {:required #{:provides :receives :has-counterparty :allows}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :receives {:unit "physical-unit" :physical-item "t-shirt-printer"}}
    :prohibited #{}
    :description "Cash purchase of equipment, saying what it allows (provide cash, receive a machine that makes production possible)"
    :journal-entry [{:debit "Equipment" :credit "Cash"}]
    :note "The business provided cash and received a machine, and said what it allows: a transformation it makes possible without being used up by it. That capacity is what makes the purchase Equipment, an asset held for use, and it is what later production events will point back to with is-allowed-by."
    :examples ["SP purchases t-shirt printer that allows future shirt printing"]
    :level 2}

   ;; ==================== Level 4: Legal & Regulatory Context ====================
   ;; Key insight: Events exist within legal frameworks that enable, require, or protect them

   :sale-under-ucc
   {:required #{:provides :receives :has-counterparty :is-allowed-by}
    :required-parameters {:provides {:unit "physical-unit"}
                          :receives {:unit "monetary-unit"}
                          :is-allowed-by {:framework "ucc"}}
    :prohibited #{}
    :description "Commercial sale enabled by Uniform Commercial Code"
    ;; The same event as a cash sale plus the legal assertion; its own
    ;; provides + has-counterparty produce the cost pair, so the template
    ;; names it too.
    :journal-entry [{:debit "Cash" :credit "Sales Revenue" :entry-label "Revenue Recognition"}
                    {:debit "Cost of Goods Sold" :credit "Finished Goods Inventory" :entry-label "Cost Recognition"}]
    :note "A cash sale, read as before: goods went out to a customer and money came in, so revenue is recognized and the goods are costed against it. is-allowed-by names the Uniform Commercial Code, the law under which a sale of goods is one the courts will enforce. It changes nothing on the entry; it records what the sale rests on."
    :examples ["SP sells t-shirts under standard commercial law"
               "SP engages in commerce enabled by UCC Article 2"]
    :level 4}

   :employment-under-law
   {:required #{:provides :receives :has-counterparty :is-allowed-by :is-required-by}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :receives {:unit "effort-unit"}
                          :is-allowed-by {:framework "employment-law"}
                          :is-required-by {:framework "employment-law"}}
    :prohibited #{}
    :description "Employment relationship with legal requirements"
    ;; `provides monetary-unit` is money that moved: the wages were paid.
    ;; An obligation still owed would be requires/provides, as
    ;; accrued-wages has.
    :journal-entry [{:debit "Wage Expense" :credit "Cash"}]
    :note "The business paid cash and received hours of work, used up as they were given, so what it paid is Wage Expense. Two laws stand behind the event: employment law made the relationship possible, and the same law compels its terms, the minimum wage among them. Neither reaches the entry; both are what the business would point to if the arrangement were questioned."
    :examples ["SP hires employee subject to minimum wage requirements"
               "SP employs staff under labor law framework"]
    :level 4}

   :copyright-protected-creation
   {:required #{:consumes :creates :is-protected-by}
    :required-parameters {:consumes {:unit "effort-unit"}
                          :creates {:unit "intellectual-property"}
                          :is-protected-by {:framework "copyright"}}
    :prohibited #{:has-counterparty}
    :description "Creative work protected by copyright"
    :journal-entry [{:debit "Design Asset" :credit "Wages Payable"}]
    :note "Original creative works are automatically protected by copyright law."
    :examples ["SP creates original t-shirt design protected by copyright"
               "SP develops artwork that receives copyright protection"]
    :level 4}

   :trademark-protected-brand
   {:required #{:consumes :creates :is-protected-by}
    :required-parameters {:consumes {:unit "effort-unit"}
                          :creates {:unit "intellectual-property"}
                          :is-protected-by {:framework "trademark"}}
    :prohibited #{:has-counterparty}
    :description "Brand/logo protected by trademark"
    :journal-entry [{:debit "Intangible Asset" :credit "Wages Payable"}]
    :note "Trademarks protect brand names, logos, and distinctive marks used in commerce."
    :examples ["SP creates company logo protected by trademark"
               "SP develops brand identity with trademark protection"]
    :level 4}

   :tax-required-filing
   ;; Paid TO somebody -- the IRS, the state -- though nothing comes back.
   {:required #{:provides :is-required-by :has-counterparty}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :is-required-by {:framework "tax-code"}}
    :prohibited #{:receives}
    :description "Tax payment required by law"
    :journal-entry [{:debit "Income Tax Expense" :credit "Cash"}]
    :note "The business provided cash and nothing came back, and it said what compelled the payment: the tax code. Money that leaves under a rule, with no asset coming in, has bought only the right to keep operating this period, and that is gone when the period is. So it is an expense, and the rule that compelled it names it: Income Tax Expense."
    :examples ["SP files and pays quarterly estimated taxes"
               "SP remits sales tax as required by state law"]
    :level 4}

   :regulatory-compliance
   ;; Paid to whoever issues the license.
   {:required #{:provides :is-required-by :has-counterparty}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :is-required-by {:framework "industry-regs"}}
    :prohibited #{}
    :description "Payment for regulatory compliance"
    :journal-entry [{:debit "Licenses Expense" :credit "Cash"}]
    :note "The business provided cash and nothing came back, and it said what compelled the payment: a regulation the business must satisfy to trade. Like the tax, the money bought this period's permission and nothing the business can hold or sell, so it is an expense of the period, named by the rule that required it: Licenses Expense."
    :examples ["SP pays for required business license"
               "SP obtains industry-required certification"]
    :level 4}

   :contract-protected-agreement
   ;; A credit sale with the law named. `receives` was required beside a
   ;; payment due in sixty days, which said the money had both arrived and
   ;; not arrived; the promise is what is actually held.
   {:required #{:has-date :provides :has-counterparty :requires :expects :is-protected-by}
    :required-parameters {:is-protected-by {:framework "contract-law"}
                          :provides {:unit "physical-unit"}
                          :requires {:action "receives" :unit "monetary-unit"}}
    :prohibited #{:receives}
    :description "Agreement protected by contract law"
    :journal-entry [{:debit "Accounts Receivable" :credit "Sales Revenue" :entry-label "Revenue Recognition"}
                    {:debit "Cost of Goods Sold" :credit "Finished Goods Inventory" :entry-label "Cost Recognition"}]
    :note "A credit sale, read as before: goods went out, the customer must pay by a date, and the business said how sure it is of collecting. is-protected-by names contract law. It changes nothing on the entry, because double-entry has no room for what stands behind a claim, but it is why the confidence is as high as it is: a customer the business could sue is a safer debtor than one it could not, and the record now says so beside the number."
    :examples ["SP enters sales contract with legal protections"
               "SP signs service agreement enforceable under contract law"]
    :level 4}

   :business-formation
   {:required #{:provides :is-allowed-by}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :is-allowed-by {:framework "state-business-law"}}
    :prohibited #{:receives}
    :description "Business entity formation under state law"
    :journal-entry [{:debit "Organization Costs" :credit "Cash"}]
    :note "The business provided cash and nothing came back, and it said what made the payment possible: state business law, under which the entity exists at all. Compare the tax: both are money out under a rule, but this one brought the company into being, and the company is still there next year. What lasts is carried, not expensed, as Organization Costs."
    :examples ["SP forms LLC under state business law"
               "SP incorporates business as permitted by state statutes"]
    :level 4}

   :gaap-compliant-reporting
   {:required #{:is-allowed-by :is-required-by}
    :required-parameters {:is-allowed-by {:framework "gaap"}
                          :is-required-by {:framework "sec-regulations"}}
    :prohibited #{}
    :description "Financial reporting under GAAP/SEC requirements"
    :journal-entry [{:debit "Reporting Expense" :credit "Accounts Payable"}]
    :note "Public companies must report financials under GAAP as required by SEC regulations."
    :examples ["SP prepares GAAP-compliant financial statements"
               "SP files SEC-required quarterly report"]
    :level 4}

   ;; ==================== Level 5: Adjusting Entries ====================
   ;; End-of-period adjustments to properly match revenues and expenses

   :depreciation-expense
   {:required #{:has-date :reports}
    :required-parameters {:reports {:category "expense" :basis "systematic-allocation"}}
    ;; A report: it selects the asset's acquisition and calculates this
    ;; period's share of its life (REPORTS-AND-ADJUSTING.org).
    :selects-kind #{:capital}
    :prohibited #{:has-counterparty :provides :receives :consumes :creates :expects :requires}
    :description "Depreciation of productive asset"
    :journal-entry [{:debit "Depreciation Expense" :credit "Accumulated Depreciation"}]
    :note "Nothing moved today; this is a report. It selects the event that brought the press in and calculates this period's share of its useful life: the press was paid for when it was bought, and its cost is spread over the periods it will produce in. This period's share is Depreciation Expense, and the credit is not to Equipment but to Accumulated Depreciation, so the books show both what the press cost and how much of that has been used up."
    :examples ["SP records monthly depreciation on t-shirt printer"
               "SP allocates equipment cost over 5-year useful life"]
    :level 5}

   :bad-debt-expense
   {:required #{:has-date :reports}
    ;; Three ways to reach the same allowance. Which one a student uses is
    ;; not what is being assessed here -- that it is an estimate, with no
    ;; exchange behind it, is.
    :required-parameters {:reports {:category "expense"
                                    :basis #{"estimation" "aging" "percent-of-sales"}}}
    :prohibited #{:has-counterparty :provides :receives :consumes :creates :expects :requires}
    :description "Allowance for doubtful accounts"
    :journal-entry [{:debit "Bad Debt Expense" :credit "Allowance for Doubtful Accounts"}]
    :note "No exchange today; the business `reports` an expense, and the basis is an estimate: from the confidences it recorded on each credit sale, from the age of what is owed, or from a share of credit sales. Some of what customers owe will never arrive, and the matching rule says the cost of that belongs with the sales that produced the debts, not with the period a customer finally fails to pay. So Bad Debt Expense is charged now, and the Allowance for Doubtful Accounts stands against Accounts Receivable, which is left as it is until a particular customer actually defaults."
    :examples ["SP estimates 2% of receivables will be uncollectible"
               "SP adjusts allowance for doubtful accounts at year-end"]
    :level 5}

   :accrued-wages
   {:required #{:has-date :reports :requires}
    ;; The promise names who is owed. Nothing else in an accrual does --
    ;; there is no exchange -- and it is what separates wages from
    ;; interest: the same reports, the same requires, a different party.
    :required-parameters {:reports {:category "expense" :basis "accrual"}
                          :requires {:action "provides" :unit "monetary-unit" :party "employees"}}
    ;; Our own obligation: `requires` states it. An `expects` beside it
    ;; (that we will meet it, near 100%) is redundant but true, so it is
    ;; accepted, as on deferred revenue, rather than marked wrong.
    :optional #{:expects}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Wages earned but not yet paid"
    :journal-entry [{:debit "Wages Expense" :credit "Wages Payable"}]
    :note "No exchange today; the business `reports` an expense on the accrual basis, and `requires` says who is owed for it: employees. The work has been done and the business has had the benefit of it in this period, so the cost belongs here, whether or not payday has come. Who the promise is to is what names the accounts: Wages Expense, and Wages Payable until the money goes out and `fulfills` closes it."
    :examples ["SP accrues $500 for wages earned but not yet paid"
               "SP records wages payable at end of pay period"]
    :level 5}

   :accrued-interest-expense
   {:required #{:has-date :reports :requires}
    :required-parameters {:reports {:category "expense" :basis "accrual"}
                          :requires {:action "provides" :unit "monetary-unit" :party "lender"}}
    ;; Our own obligation: `requires` states it. An `expects` beside it
    ;; (that we will meet it, near 100%) is redundant but true, so it is
    ;; accepted, as on deferred revenue, rather than marked wrong.
    :optional #{:expects}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Interest incurred but not yet paid"
    :journal-entry [{:debit "Interest Expense" :credit "Interest Payable"}]
    :note "No exchange today; the business `reports` an expense on the accrual basis, and `requires` says who is owed it: the lender. Interest is the cost of having had the money for the period, and it runs up as time passes, whether or not any is due yet. The lender named on the promise is what makes it Interest Expense and Interest Payable rather than some other accrual."
    :examples ["SP accrues interest on notes payable"
               "SP records interest expense for the month"]
    ;; With the notes, where the student first meets one.
    :level 7}

   :prepaid-expense-adjustment
   {:required #{:has-date :reports}
    :required-parameters {:reports {:category "expense" :basis "time-based"}}
    ;; A report: it selects the prepayment and calculates this period's
    ;; share of its term.
    :selects-kind #{:prepaid}
    :prohibited #{:has-counterparty :provides :receives :consumes :creates :expects :requires}
    :description "Recognizing expense from prepaid asset"
    :journal-entry [{:debit "Insurance Expense" :credit "Prepaid Insurance"}]
    :note "No exchange today; this is a report. It selects the prepayment and calculates the share of its term that falls in this period. The money went out earlier and bought cover for a term, recorded then as Prepaid Expense, an asset, because the term was still ahead. Part of it is now behind, and that part is used up: the asset falls by this period's share and the expense takes it. The amount is the prepayment divided over its term, times the months of it this period used."
    :examples ["SP recognizes one month of prepaid insurance as expense"
               "SP adjusts prepaid rent for expired portion"]
    :level 5}

   :unearned-revenue-adjustment
   {:required #{:has-date :reports :fulfills}
    :required-parameters {:reports {:category "revenue" :basis "earned"}
                          :fulfills {:action "requires"}}
    :prohibited #{:has-counterparty :provides :receives}
    :fulfills-kind #{:advance}
    :description "Earning previously deferred revenue"
    :journal-entry [{:debit "Unearned Revenue" :credit "Revenue"}]
    :note "No exchange today; the business `reports` revenue, on the basis that the performance obligation is now satisfied, and `fulfills` names the advance it was owed for. The customer paid earlier, and the business recorded Unearned Revenue then, a liability, because it still owed the goods or the service. Now it has delivered: the debt is gone and the revenue is earned, in this period, which is the only one it can belong to."
    :examples ["SP earns portion of advance payment by delivering shirts"
               "SP recognizes revenue as service is performed"]
    :level 5}

   ;; ==================== Level 6: Equity Transactions ====================
   ;; Owner investments, withdrawals, and dividends

   :owner-investment
   {:required #{:has-date :receives :provides :has-counterparty}
    :required-parameters {:receives {:unit "monetary-unit"}
                          :provides {:unit "ownership-units"}}
    :prohibited #{:requires :expects :consumes :creates}
    :description "Owner contributes capital to business"
    :journal-entry [{:debit "Cash" :credit "Common Stock"}]
    :note "Owners invest money in exchange for ownership interest. This increases both assets and equity."
    :examples ["SP's parents invest $20,000 for 20% ownership"
               "Owner contributes additional capital to the business"]
    :level 6}

   :stock-issuance
   {:required #{:has-date :receives :provides :has-counterparty}
    :required-parameters {:receives {:unit "monetary-unit"}
                          :provides {:unit "ownership-units"}}
    :prohibited #{:requires :expects :consumes :creates}
    :description "Corporation issues stock for cash"
    :journal-entry [{:debit "Cash" :credit "Common Stock"}]
    :note "Corporations raise capital by issuing shares of stock to investors."
    :examples ["SP Corp issues 1,000 shares at $10 per share"
               "Company conducts initial public offering"]
    :level 6}

   :dividend-declaration
   {:required #{:has-date :reports :requires}
    :required-parameters {:reports {:category "distribution" :basis "declared"}
                          :requires {:action "provides" :unit "monetary-unit"}}
    ;; Our own obligation: `requires` states it. An `expects` beside it
    ;; (that we will meet it, near 100%) is redundant but true, so it is
    ;; accepted, as on deferred revenue, rather than marked wrong.
    :optional #{:expects}
    :prohibited #{:has-counterparty :provides :receives}
    :description "Board declares dividend to stockholders"
    ;; 2101 debits a temporary Dividends account, closed to Retained
    ;; Earnings at year end (ACCT 2101 equity T-accounts, Topic 9).
    :journal-entry [{:debit "Dividends" :credit "Dividends Payable"}]
    :note "When declared, dividends become a liability. The Dividends account records the distribution and is closed to Retained Earnings at year end."
    :examples ["Board declares $0.50 per share dividend"
               "SP declares quarterly dividend to stockholders"]
    :level 6}

   ;; Collecting what a customer owed, and paying what the business owed a
   ;; supplier: keeping a trade promise. The commonest settlements in 2101,
   ;; and until the capstone the teaching model had no classification for
   ;; either -- only the simulation's ad-hoc templates.
   :receivable-collection
   {:required #{:has-date :receives :has-counterparty :fulfills}
    :required-parameters {:receives {:unit "monetary-unit"}
                          :fulfills {:action "requires"}}
    :fulfills-kind #{:receivable}
    :prohibited #{:provides :requires :expects}
    :description "Collecting what a customer owed for goods already provided"
    :journal-entry [{:debit "Cash" :credit "Accounts Receivable"}]
    :note "The claim is cleared by the payment. Nothing is earned today: the revenue was recognized when the goods went out."
    :level 5}

   :payable-payment
   {:required #{:has-date :provides :has-counterparty :fulfills}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :fulfills {:action "requires"}}
    :fulfills-kind #{:payable}
    :prohibited #{:receives :requires :expects}
    :description "Paying a supplier what the business owed for goods already received"
    :journal-entry [{:debit "Accounts Payable" :credit "Cash"}]
    :note "The debt is cleared by the payment. Nothing is bought today: the goods came in when the promise was made."
    :level 5}

   :dividend-payment
   {:required #{:has-date :provides :has-counterparty :fulfills}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :fulfills {:action "requires"}}
    :fulfills-kind #{:declared}
    :prohibited #{:receives :expects :requires}
    :description "Payment of previously declared dividend"
    :journal-entry [{:debit "Dividends Payable" :credit "Cash"}]
    :note "The dividend payable liability is settled when cash is paid to stockholders."
    :examples ["SP pays declared dividend to stockholders"
               "Quarterly dividend payment processed"]
    :level 6}

   :owner-withdrawal
   {:required #{:has-date :provides :receives :has-counterparty}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :receives {:unit "ownership-units"}}
    ;; Keeping an earlier promise is not a draw, however alike the cash
    ;; looks: the derivation's :owner-drawing rule excludes it too.
    :prohibited #{:requires :expects :fulfills}
    :description "Owner withdraws capital from business"
    :journal-entry [{:debit "Owner's Drawing" :credit "Cash"}]
    :note "In sole proprietorships and partnerships, owners can withdraw funds. The business pays cash and receives back part of the owner's ownership interest, so equity is smaller by what they took."
    :examples ["SP withdraws $1,000 for personal use"
               "Partner takes monthly draw from business"]
    :level 6}

   ;; ==================== Level 7: Notes and Interest ====================
   ;; Borrowing and lending with explicit interest

   :notes-payable-issuance
   {:required #{:has-date :receives :has-counterparty :requires}
    :required-parameters {:receives {:unit "monetary-unit"}
                          :requires {:action "provides" :unit "monetary-unit"}}
    ;; Our own obligation: `requires` states it. An `expects` beside it
    ;; (that we will meet it, near 100%) is redundant but true, so it is
    ;; accepted, as on deferred revenue, rather than marked wrong.
    :optional #{:expects}
    :prohibited #{:provides}
    :description "Borrow money with formal note"
    :journal-entry [{:debit "Cash" :credit "Notes Payable"}]
    :note "Notes payable are formal written promises to pay a specific amount, usually with interest."
    :examples ["SP borrows $10,000 from bank with 12-month note"
               "SP signs promissory note for equipment financing"]
    :level 7}

   :notes-payable-payment
   {:required #{:has-date :provides :has-counterparty :fulfills}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :fulfills {:action "requires"}}
    :fulfills-kind #{:borrowing}
    :prohibited #{:receives :expects}
    :description "Pay principal on notes payable"
    :journal-entry [{:debit "Notes Payable" :credit "Cash"}]
    :note "When the note matures, the principal must be repaid. Interest is recorded separately."
    :examples ["SP repays $10,000 note at maturity"
               "Monthly principal payment on installment note"]
    :level 7}

   :interest-payment
   {:required #{:has-date :provides :has-counterparty :fulfills}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :fulfills {:action "requires"}}
    :fulfills-kind #{:accrued}
    :prohibited #{:receives :expects}
    :description "Pay accrued interest"
    :journal-entry [{:debit "Interest Payable" :credit "Cash"}]
    :note "Paying the interest that was previously accrued. Reduces the interest payable liability."
    :examples ["SP pays $100 interest on bank note"
               "Monthly interest payment on loan"]
    :level 7}

   :notes-receivable-creation
   ;; What makes this a loan rather than a credit sale is WHAT SP GAVE:
   ;; money, not merchandise. `sale-on-credit` asks for provides
   ;; physical-unit; this asks for monetary. The two cannot be confused,
   ;; so nothing here needs to forbid `requires` -- and forbidding it was
   ;; suppressing a real promise. The borrower is bound to repay, exactly
   ;; as a credit customer is, and `requires` is how a promise is
   ;; recorded whichever way it runs. `expects` sits beside it because
   ;; repayment is the borrower's decision, not SP's.
   {:required #{:has-date :provides :has-counterparty :requires :expects}
    :required-parameters {:provides {:unit "monetary-unit"}
                          :requires {:action "receives" :unit "monetary-unit"}
                          :expects {:confidence :any}}
    :prohibited #{:receives}
    :description "Lend money to another party"
    :journal-entry [{:debit "Notes Receivable" :credit "Cash"}]
    :note "Notes receivable are amounts owed to the business, usually with interest."
    :examples ["SP lends $5,000 to supplier with promissory note"
               "SP accepts note receivable from customer"]
    :level 7}

   :interest-revenue-accrual
   ;; The mirror of :accrued-interest-expense, promise and all (decided
   ;; 2026-10-05): the borrower is to pay the business, and `requires`
   ;; says so. An `expects` beside it -- how sure the business is of
   ;; collecting -- is accepted, as on the note itself.
   {:required #{:has-date :reports :requires}
    :required-parameters {:reports {:category "revenue" :basis "accrual"}
                          :requires {:action "receives" :unit "monetary-unit" :party "borrower"}}
    :optional #{:expects}
    :prohibited #{:has-counterparty :provides :receives :consumes :creates}
    :description "Accrue interest earned but not yet received"
    :journal-entry [{:debit "Interest Receivable" :credit "Interest Revenue"}]
    :note "The mirror of the expense accrual. No exchange today; the business `reports` revenue on the accrual basis, and `requires` says who is to pay it: the borrower. Interest is earned by having lent the money for the period, and it belongs to this period whether or not any has arrived. The borrower named on the promise is what makes it Interest Receivable and Interest Revenue."
    :examples ["SP accrues interest earned on notes receivable"
               "Monthly interest revenue recognition"]
    :level 7}})

;; ==================== Assertion-Account Mapping ====================
;; Maps assertions and their parameters to accounts and JE effects.
;; This enables the UI to show which assertion ties to which account.

;; Build accounts-by-physical-item dynamically from physical-items
(def ^:private accounts-by-physical-item
  "Derived map of physical item keys to their receiving accounts."
  (into {:default "Asset"}
        (for [[item-key item-def] physical-items]
          [item-key (:account item-def)])))

(def assertion-account-mapping
  "Maps assertion patterns to their corresponding accounts and JE effects."
  {:provides
   {:monetary-unit {:account "Cash" :effect :credit :description "Providing cash"}
    :physical-unit {:account "Sales Revenue" :effect :credit :description "Providing goods/services"}}

   :receives
   {:monetary-unit {:account "Cash" :effect :debit :description "Receiving cash"}
    :physical-unit {:accounts-by-physical-item accounts-by-physical-item
                    :effect :debit
                    :description "Receiving physical asset"}}

   ;; Promises make the accounts, in both directions: what the business
   ;; owes is a liability, what it is owed is an asset. This map had the
   ;; two assets under `expects`, from before the two assertions were
   ;; separated -- so the feedback credited a receivable and a prepaid to
   ;; the student's confidence figure, on the same screen as the note
   ;; saying a confidence never reaches the entry.
   :requires
   {:provides-monetary-unit {:account "Accounts Payable" :effect :credit
                             :description "Obligation to pay (liability)"}
    :provides-physical-unit {:account "Unearned Revenue" :effect :credit
                             :description "Obligation to deliver (liability)"}
    :receives-monetary-unit {:account "Accounts Receivable" :effect :debit
                             :description "A promise of payment (asset)"}
    :receives-physical-unit {:account "Prepaid Expense" :effect :debit
                             :description "A promise of goods paid for ahead (asset)"}
    :receives-service-unit {:account "Prepaid Expense" :effect :debit
                            :description "A promise of service paid for ahead (asset)"}}

   ;; Nothing. A probability is neither settled nor a money amount, so it
   ;; adds no line -- which is what the entry's own note says.
   :expects {}})

;; Derived helper - kept for backward compatibility but now derives from physical-items
(def physical-item-accounts
  "Maps physical items to their journal entry accounts (derived from physical-items)."
  (into {}
        (for [[item-key item-def] physical-items]
          [(name item-key)
           (if (:provides-account item-def)
             (:provides-account item-def)  ;; Use provides-account for items that can be sold
             (:account item-def))])))

(defn resolve-assertion-to-account
  "Given an assertion and its parameters, determine the linked account.
   Returns a map with :account, :effect, and :description if a mapping exists."
  [assertion-code params]
  (case assertion-code
    :has-counterparty
    ;; Counterparty applies to both sides of the transaction
    {:assertion :has-counterparty
     :params params
     :description "The other party to the transaction"}

    :provides
    (let [unit (or (:unit params) "monetary-unit")
          mapping (get-in assertion-account-mapping [:provides (keyword unit)])]
      (when mapping
        (assoc mapping :assertion :provides :params params)))

    :receives
    (let [unit (or (:unit params) "monetary-unit")
          physical-item (:physical-item params)]
      (if (= unit "physical-unit")
        (let [base-mapping (get-in assertion-account-mapping [:receives :physical-unit])
              account (get-in base-mapping [:accounts-by-physical-item (keyword physical-item)]
                              (get-in base-mapping [:accounts-by-physical-item :default]))]
          {:account account
           :effect (:effect base-mapping)
           :description (:description base-mapping)
           :assertion :receives
           :params params
           :physical-item physical-item})
        (let [mapping (get-in assertion-account-mapping [:receives (keyword unit)])]
          (when mapping
            (assoc mapping :assertion :receives :params params)))))

    :requires
    (let [action (:action params)
          unit (:unit params)
          key (keyword (str action "-" unit))
          mapping (get-in assertion-account-mapping [:requires key])]
      (when mapping
        (assoc mapping :assertion :requires :params params)))

    :expects
    (let [action (:action params)
          unit (:unit params)
          key (keyword (str action "-" unit))
          mapping (get-in assertion-account-mapping [:expects key])]
      (when mapping
        (assoc mapping :assertion :expects :params params)))

    ;; No mapping for other assertion types
    nil))

(defn build-assertion-linkages
  "Build a map of assertion linkages from the selected assertions.
   Returns a map of assertion-code -> linkage-data."
  [assertions-map]
  (into {}
        (for [[code params] assertions-map
              :let [linkage (resolve-assertion-to-account code params)]
              :when linkage]
          [code linkage])))

(defn position-requirement-met?
  "Does the item named by this assertion occupy the required position?

   A classification can depend on more than the event in front of you. An
   acquisition is an equipment purchase because the thing acquired turns
   out to be productive, and it is an inventory purchase because the
   thing acquired is an input to something SP can do -- neither of which
   the acquisition itself says. The record says it, across events.

   This is the point at which classification stops being a property of a
   sentence and becomes a property of the paragraph."
  [assertions-map requirement context]
  (let [events (concat (:events context) [assertions-map])]
    ;; A practice problem is a sentence with no paragraph: it stands
    ;; alone, and nothing the student can say about a purchase of blank
    ;; shirts makes them an input -- that was said when the printer was
    ;; bought, in a record the drill does not have. Grading such a
    ;; problem on its position would make the drill unpassable, so a
    ;; caller that knows the problem is standalone says so and the
    ;; position is not assessed. The Guided Year and the simulation pass
    ;; the student's own ledger instead, and there positions are read.
    (or (:standalone? context)
    (every? (fn [[assertion-code wanted]]
              (let [flows (let [v (get assertions-map assertion-code)]
                            (cond (nil? v) [] (sequential? v) v :else [v]))]
                (some (fn [flow]
                        (= wanted (chain/inventory-position events (chain/flow-item flow))))
                      flows)))
            requirement))))

(defn- param-value-ok?
  "Does a student's parameter value satisfy what the classification asks?
   A required value of :any means the student must supply one -- a
   confidence level on an expectation, say -- but the figure is theirs."
  [actual wanted]
  (cond (= wanted :any) (some? actual)
        (set? wanted)   (contains? wanted actual)
        :else           (= actual wanted)))

(defn parameters-match?
  "Check if student parameters match required parameters for an assertion.

   A flow assertion may hold several flows: printing a shirt consumes a
   blank shirt AND ink, and the research model writes `consumes` as a
   list for exactly that reason. A requirement is satisfied when ANY of
   the flows meets it -- the classification asks whether the event
   consumes physical goods, not whether every single thing consumed is
   the same kind. The derivation fires per flow, so each still gets its
   own line."
  [student-params required-params]
  (let [flows (cond (nil? student-params)        [{}]
                    (sequential? student-params) student-params
                    :else                        [student-params])
        matches? (fn [params]
                   (every? (fn [[param-key param-value]]
                             (param-value-ok? (get params param-key) param-value))
                           required-params))]
    (boolean (some matches? flows))))

(defn- param-failure-kind
  "Why an assertion's parameters do not satisfy a classification: :blank
   when the student has not filled the required keys in, :wrong when they
   filled one in with something else. nil when they match.

   The two are different mistakes and should not be scored alike. Leaving
   the confidence slider alone is not the same as saying the customer
   owes goods."
  [student-params required-params]
  (when-not (parameters-match? student-params required-params)
    (let [flows (cond (nil? student-params)        [{}]
                      (sequential? student-params) student-params
                      :else                        [student-params])]
      (if (some (fn [[k wanted]]
                  (and (some #(some? (get % k)) flows)
                       (not (some #(param-value-ok? (get % k) wanted) flows))))
                required-params)
        :wrong
        :blank))))

(defn generate-dynamic-hints
  "Generate dynamic hints by comparing student assertions to a classification pattern.
   Returns a map with :missing-assertions, :incorrect-assertions, :missing-parameters.
   Given the record, also whether `fulfills` names the promise this keeps."
  [assertions-map classification-key & [context]]
  (let [classification (get classifications classification-key)
        {:keys [required prohibited optional required-parameters]} classification
        assertion-keys (set (keys assertions-map))

        ;; Missing assertions
        missing-assertions (clojure.set/difference required assertion-keys)

        ;; Prohibited assertions that are present
        incorrect-assertions (clojure.set/intersection assertion-keys prohibited)

        ;; Present, not forbidden, but not part of this classification
        ;; either. Unsaid, a near miss reads as an unexplained rejection.
        extra-assertions (clojure.set/difference assertion-keys required (or optional #{})
                                                 prohibited #{:has-date})

        ;; Assertions present but with wrong/missing parameters
        missing-parameters (when required-parameters
                            (into {}
                                  (for [[assertion-code required-params] required-parameters
                                        :when (contains? assertion-keys assertion-code)
                                        :let [student-params (get assertions-map assertion-code)]
                                        [param-key param-value] required-params
                                        :when (not (param-value-ok? (get student-params param-key) param-value))]
                                    [assertion-code {param-key param-value}])))]

    {:missing-assertions missing-assertions
     :incorrect-assertions incorrect-assertions
     :extra-assertions extra-assertions
     :missing-parameters missing-parameters
     ;; Which expectation the answer wants, so a hint can name it.
     :expects-spec (get required-parameters :expects)
     :allows-spec (get required-parameters :allows)
     :fulfills-unmet (let [kinds (:fulfills-kind classification)]
                       (when (and kinds context (contains? assertion-keys :fulfills)
                                  (not (fulfills-requirement-met? assertions-map kinds context)))
                         kinds))
     :source-unmet (let [kinds (:selects-kind classification)]
                     (when (and kinds context (contains? assertion-keys :reports)
                                (not (source-requirement-met? assertions-map kinds context)))
                       kinds))
     :figure-unmet (let [kinds (:selects-kind classification)]
                     (boolean (and kinds context (contains? assertion-keys :reports)
                                   (source-requirement-met? assertions-map kinds context)
                                   (not (figure-requirement-met? assertions-map context)))))
     :variety-unmet (and (:checks-variety? classification) context
                         (contains? assertion-keys :creates)
                         (not (variety-allowed? assertions-map context)))}))

(defn- format-param-key
  "Convert parameter key to human-readable form."
  [param-key]
  (case param-key
    :unit "Unit Type"
    :physical-item "Item"
    :quantity "Quantity"
    :action "Action"
    :name "Name"
    :date "Date"
    :category "Recognition Type"
    :basis "Measurement Basis"
    :capacity "Enabled by"
    ;; Default: capitalize and replace hyphens with spaces
    (clojure.string/replace (clojure.string/capitalize (name param-key)) "-" " ")))

(defn- format-param-value
  "Convert parameter value to human-readable form."
  [param-key param-value]
  (case param-key
    :unit (case param-value
            "monetary-unit" "Cash/Money"
            "physical-unit" "Physical Units"
            "time-unit" "Time"
            "effort-unit" "Effort/Labor"
            param-value)
    :physical-item (if-let [item-def (get physical-items (keyword param-value))]
                     (:label item-def)
                     param-value)
    :capacity (if-let [item-def (get physical-items (keyword param-value))]
                (:label item-def)
                param-value)
    :action (case param-value
              "provides" "Provide"
              "receives" "Receive"
              param-value)
    :category (case param-value
                "revenue" "Revenue"
                "expense" "Expense/Cost"
                "gain" "Gain"
                "loss" "Loss"
                param-value)
    :basis (case param-value
             "cash-received" "Equal to cash received"
             "cash-paid" "Equal to cash paid"
             "cost-of-goods" "Equal to cost of goods provided"
             "service-value" "Equal to value of service performed"
             param-value)
    ;; Default: just return value
    param-value))

(defn- expects-hint-label
  "Name the expectation a classification wants, from its parameters."
  [spec]
  (let [action (some-> (:action spec) name)]
    (cond
      ;; Which purpose is the question itself, so the hint stops at
      ;; saying that one is missing.
      (#{"provides" "consumes"} action)
      "Expects (what the business means to do with the goods it received)"
      (= "receives" action)
      "Expects (how sure the business is that it will receive what it paid for)"
      :else
      "Expects (how sure the business is that the other party will pay)")))

(def ^:private promise-kind-phrases
  {:declared "the dividend the board declared"
   :borrowing "the note the business signed"
   :accrued "the interest (or wages) the business accrued"
   :payable "what the business owes a supplier"
   :receivable "what a customer owes the business"
   :lending "the note a borrower signed"
   :advance "the advance a customer paid"})

(def ^:private missing-questions
  "What each assertion records, asked of the transaction. A list of names
   (\"Missing assertions: Has Counterparty, Creates\") tells a student
   what to click, not what they left out of the story -- and when the
   entry is already right, the story is all that is missing."
  {:has-date         "When did it happen? (has-date)"
   :has-counterparty "Who was on the other side? (has-counterparty)"
   :provides         "What went out? (provides)"
   :receives         "What came in? (receives)"
   :consumes         "What was used up? (consumes)"
   :creates          "What did this make? (creates)"
   :requires         "What is promised for later, and by whom? (requires)"
   :fulfills         "Which earlier promise does this keep? (fulfills)"
   :is-allowed-by    "What made this possible? (is-allowed-by)"
   :is-required-by   "What rule required it? (is-required-by)"
   :is-protected-by  "What protects what was made? (is-protected-by)"
   :reports          "What is being recognized, and on what basis? (reports)"})

(defn format-hints
  "Format hints from dynamic hint data into human-readable strings."
  [hint-data]
  (let [{:keys [missing-assertions incorrect-assertions extra-assertions missing-parameters
                fulfills-unmet]} hint-data
        hints []]
    (cond-> hints
      ;; A design's variety printed without citing the design, or a
      ;; design cited for shirts it does not print.
      (:variety-unmet hint-data)
      (conj "What was printed and what allowed it have to agree. Shirts of a design's variety are allowed by the printer AND that design (is-allowed-by both); plain printed shirts need only the printer.")

      ;; The report does not say which event it is about.
      (seq (:source-unmet hint-data))
      (conj (str "A report is about an event in the record. Say which one this one selects: "
                 (clojure.string/join " or " (map {:prepaid "the prepayment" :capital "the equipment's purchase"} (:source-unmet hint-data)))
                 "."))

      ;; The right event, the right method, and a figure that is not
      ;; what they come to.
      (:figure-unmet hint-data)
      (conj "The amount is not this period's share of that event. What the record says is under the sentence: the cost, the term or life, and the months of it that fell in this period. Work it out again.")

      ;; Fulfills is present but keeps the wrong promise, or none.
      (seq fulfills-unmet)
      (conj (str "Fulfills has to name the promise this keeps: "
                 (clojure.string/join " or " (keep promise-kind-phrases fulfills-unmet))
                 ". Choose it from the record's open promises."))

      (seq extra-assertions)
      (conj (str "Not part of this one: "
                (clojure.string/join ", " (map #(get assertion-labels % (name %))
                                               extra-assertions))))

      ;; "Expects" alone names two different things: what goods just
      ;; bought are FOR, and how sure the business is of someone else's
      ;; future action. A student who knows the second reads "missing
      ;; Expects" on a purchase as a mistake about the payment. The retry
      ;; is a new problem, so the hint has to carry the distinction.
      (seq missing-assertions)
      (conj (str "Missing: "
                (clojure.string/join " · " (map #(cond
                                                   (= :expects %) (expects-hint-label (:expects-spec hint-data))
                                                   ;; a stock: what having the goods makes possible
                                                   (and (= :allows %) (:action (:allows-spec hint-data)))
                                                   "What does having these goods allow: selling them, or using them up? (allows)"
                                                   (missing-questions %) (missing-questions %)
                                                   :else (get assertion-labels % (name %)))
                                                missing-assertions))))

      ;; Present tense for what happened; a promise for what is due. The
      ;; student who writes "receives cash" on a credit sale has put a
      ;; future flow in the present, and "Incorrect: Receives" does not
      ;; say so.
      (and (seq (clojure.set/intersection incorrect-assertions #{:receives :provides}))
           (seq (clojure.set/intersection missing-assertions #{:requires :expects})))
      (conj (str "provides and receives are for what actually moved today. "
                 (cond
                   (not (contains? missing-assertions :requires))
                   "What was paid for is still to come. Record how sure the business is of getting it: `expects`."
                   (contains? incorrect-assertions :receives)
                   "Nothing came in today -- it is promised for later, and a promise is `requires` (with `expects` if you want a probability on it)."
                   :else
                   "Nothing went out today -- it is promised for later, and a promise is `requires`.")))

      ;; The lesson, not just the label: this is the assertion students
      ;; forget on a design after remembering it on a printer.
      (contains? missing-assertions :allows)
      (conj "A thing that makes products -- a printer, a design -- isn't an asset until the record says what it is for. What does it turn into what? Say it with allows.")

      (seq incorrect-assertions)
      (conj (str "Incorrect assertions: "
                (clojure.string/join ", " (map #(get assertion-labels % (name %))
                                               incorrect-assertions))))

      (seq missing-parameters)
      (into (for [[assertion-code params] missing-parameters]
              (str "For " (get assertion-labels assertion-code (name assertion-code))
                   ": "
                   (clojure.string/join ", " (for [[param-key param-value] params]
                                               (if (= param-value :any)
                                                 (str (format-param-key param-key) " needs a value")
                                                 ;; "action should be receives" read as a
                                                 ;; rule fragment (c9); say whose action it is.
                                                 (if (and (= param-key :action) (contains? #{:requires :expects} assertion-code))
                                                   (str "the business is the one to " (get {"receives" "receive" "provides" "provide"} (name param-value) (name param-value))
                                                        " here -- set action to " (name param-value))
                                                   (str (format-param-key param-key)
                                                        " should be "
                                                        (format-param-value param-key param-value))))))))))))

(defn augment-journal-entry
  "Attach each journal entry line's amount, taken from the derivation.

   The template names the accounts; the rulebook decides what each line
   is worth. A line is priced by the rule that produced it, so a sale's
   Cost Recognition pair carries the COST of the goods -- recovered from
   the events that acquired or produced them -- and not the price they
   sold for.

   Falls back to the transaction's monetary amount only for template
   lines the rulebook does not yet derive (the L4-L7 build-out queue),
   so partial coverage degrades to the old behavior rather than to a
   blank. nil means the record does not price this line; downstream must
   render it as unknown and must never invent a figure."
  ([journal-entry assertions-map] (augment-journal-entry journal-entry assertions-map nil))
  ([journal-entry assertions-map context]
   (let [derived  (je-derive/derive-entry assertions-map {} context)
         by-acct  (into {} (map (juxt :account identity)) (:lines derived))
         fallback (:amount derived)]
     (if (and (sequential? journal-entry) (every? map? journal-entry))
       (mapv (fn [entry]
               (let [d (or (get by-acct (:debit entry))
                           (get by-acct (:credit entry)))]
                 (assoc entry :amount (if d (:amount d) fallback))))
             journal-entry)
       ;; :journal-entry :derived -- the classification declines to name a
       ;; template and defers to the rulebook, which is where all of this
       ;; is headed. Pair the derived sides into the conventional
       ;; debit/credit rows the UI and the ledger expect.
       (let [debits  (filterv #(= :debit  (:side %)) (:lines derived))
             credits (filterv #(= :credit (:side %)) (:lines derived))]
         (mapv (fn [d c]
                 {:debit  (:account d)
                  :credit (:account c)
                  :amount (or (:amount d) (:amount c))})
               (concat debits (repeat nil))
               (take (max (count debits) (count credits))
                     (concat credits (repeat nil)))))))))

(defn classify-transaction
  "Match student-selected assertions to classification rules.
   student-assertions can be either:
   - A set of keywords (old format): #{:provides :receives}
   - A map with parameters (new format): {:provides {:unit 'physical-unit'} :receives {:unit 'monetary-unit'}}
   correct-classification (optional): The expected correct classification for this problem
   context (optional): {:cost-basis ...} -- what prior recorded events
     establish the goods cost, so cost lines can be priced from the
     student's own ledger rather than left unpriced."
  [student-assertions & {:keys [correct-classification context]}]
  (let [;; Convert to map format if it's a set
        assertions-map (if (set? student-assertions)
                         (into {} (map (fn [k] [k {}]) student-assertions))
                         student-assertions)
        assertion-keys (set (keys assertions-map))

        has-any-parameters? (some (fn [[_ params]] (seq params)) assertions-map)

        ;; Assertions any event may carry without changing what it IS.
        ;; A date does not distinguish a purchase from a production run;
        ;; every event has one, and the sentence builder fills it in
        ;; before the student types anything. Treating it as an "extra"
        ;; disqualified 21 of the 45 classifications for any student who
        ;; left the date where the UI put it -- which is all of them.
        ;; A classification that genuinely objects to a date can still
        ;; say so: :prohibited is checked separately and still wins.
        universal-context #{:has-date}

        exact-matches (for [[class-key {:keys [required prohibited optional required-parameters
                                              requires-missing-parameters requires-position
                                              fulfills-kind checks-variety? selects-kind]}] classifications
                            :when (and
                                   ;; All required assertions present
                                   (clojure.set/subset? required assertion-keys)
                                   ;; No prohibited assertions present
                                   (empty? (clojure.set/intersection assertion-keys prohibited))
                                   ;; No extra assertions beyond required+optional
                                   (clojure.set/subset? assertion-keys
                                                       (clojure.set/union required (or optional #{})
                                                                          universal-context))
                                   ;; If requires-missing-parameters, check that NO parameters are specified
                                   (or (not requires-missing-parameters)
                                       (not has-any-parameters?))
                                   ;; The record must also put the thing in
                                   ;; the position this classification is
                                   ;; about -- see position-requirement-met?
                                   (or (nil? requires-position)
                                       (position-requirement-met? assertions-map requires-position context))
                                   ;; A payment keeps a particular promise.
                                   (or (nil? fulfills-kind)
                                       (fulfills-requirement-met? assertions-map fulfills-kind context))
                                   ;; A design's variety needs that design.
                                   (or (not checks-variety?)
                                       (variety-allowed? assertions-map context))
                                   ;; A report is about the event it selects,
                                   ;; and its figure is that event's share.
                                   (or (nil? selects-kind)
                                       (and (source-requirement-met? assertions-map selects-kind context)
                                            (figure-requirement-met? assertions-map context)))
                                   ;; Check parameters match if required-parameters specified
                                   (or (nil? required-parameters)
                                       (every? (fn [[assertion-code required-params]]
                                                 (parameters-match?
                                                   (get assertions-map assertion-code)
                                                   required-params))
                                               required-parameters)))]
                        class-key)

        all-distances (when (empty? exact-matches)
                        (for [[class-key {:keys [required prohibited optional required-parameters
                                                 fulfills-kind selects-kind]}] classifications]
                          (let [optional-set (or optional #{})
                                ;; Naming the wrong promise, or none, is a
                                ;; parameter wrong, not a near miss of nothing.
                                fulfills-unmet? (or (and fulfills-kind
                                                         (contains? assertion-keys :fulfills)
                                                         (not (fulfills-requirement-met? assertions-map fulfills-kind context)))
                                                    (and selects-kind
                                                         (contains? assertion-keys :reports)
                                                         (not (and (source-requirement-met? assertions-map selects-kind context)
                                                                   (figure-requirement-met? assertions-map context)))))
                                allowed-set (clojure.set/union required optional-set
                                                               universal-context)
                                missing (clojure.set/difference required assertion-keys)
                                extra-prohibited (clojure.set/intersection assertion-keys prohibited)
                                extra-unrequired (clojure.set/difference assertion-keys allowed-set)
                                ;; Calculate parameter mismatches for assertions that ARE present
                                present-assertions (clojure.set/intersection required assertion-keys)
                                param-failures (if (and required-parameters (seq present-assertions))
                                                 (frequencies
                                                   (keep (fn [assertion-code]
                                                           (when-let [required-params (get required-parameters assertion-code)]
                                                             (param-failure-kind
                                                               (get assertions-map assertion-code)
                                                               required-params)))
                                                         present-assertions))
                                                 {})
                                param-mismatches (+ (get param-failures :wrong 0)
                                                    (get param-failures :blank 0))
                                distance (+ (* (:missing-assertion distance-weights) (count missing))
                                           (* (:prohibited-assertion distance-weights) (count extra-prohibited))
                                           (* (:unrequired-assertion distance-weights) (count extra-unrequired))
                                           (* (:parameter-mismatch distance-weights) (get param-failures :wrong 0))
                                           (* (:parameter-blank distance-weights) (get param-failures :blank 0))
                                           (if fulfills-unmet? (:parameter-mismatch distance-weights) 0))
                                ;; Count parameter matches for tiebreaking
                                param-matches (if (and required-parameters (seq present-assertions))
                                                (count
                                                  (filter (fn [[assertion-code required-params]]
                                                            (when (contains? assertion-keys assertion-code)
                                                              (parameters-match?
                                                                (get assertions-map assertion-code)
                                                                required-params)))
                                                          required-parameters))
                                                0)
                                ;; Count total required parameter keys that match student values
                                ;; (rewards more specific classifications when params match)
                                param-specificity (if (and required-parameters (seq present-assertions))
                                                   (reduce + 0
                                                     (for [[assertion-code required-params] required-parameters
                                                           :when (contains? assertion-keys assertion-code)
                                                           [param-key param-value] required-params
                                                           :when (param-value-ok? (get (get assertions-map assertion-code) param-key)
                                                                                  param-value)]
                                                       1))
                                                   0)]
                            {:type class-key
                             :position-unmet (boolean
                                               (and (get-in classifications [class-key :requires-position])
                                                    (not (position-requirement-met?
                                                           assertions-map
                                                           (get-in classifications [class-key :requires-position])
                                                           context))))
                             :distance distance
                             :missing missing
                             :extra-prohibited extra-prohibited
                             :extra-unrequired extra-unrequired
                             :param-mismatches param-mismatches
                             :param-matches param-matches
                             :param-specificity param-specificity})))

        closest (when all-distances
                  ;; Sort by distance first, then use tiebreakers
                  (first (sort-by (juxt :distance
                                       ;; Tiebreaker 1: Prefer more specific parameter matches (negative for desc sort)
                                       #(- (:param-specificity %))
                                       ;; Tiebreaker 2: Prefer more required assertions present (negative for desc sort)
                                       #(- (count (clojure.set/intersection
                                                    (get-in classifications [(:type %) :required])
                                                    assertion-keys)))
                                       ;; Tiebreaker 3: Prefer lower level (simpler concepts)
                                       #(get-in classifications [(:type %) :level] 0)
                                       ;; Tiebreaker 4: Prefer more prohibitions (stricter rules, negative for desc)
                                       #(- (count (get-in classifications [(:type %) :prohibited]))))
                                  all-distances)))

        ;; Every classification still within reach, and exactly what each
        ;; would require. You cannot put a transaction in an account until
        ;; you have said what the thing is: when several classifications
        ;; are close, the honest answer is not to guess the nearest one
        ;; but to show what distinguishes them and let the student assert
        ;; the difference. This is the GAAP requirement made explicit --
        ;; here is what "inventory" demands of your record, here is what
        ;; "equipment" demands, now say which you mean.
        candidates (when (seq all-distances)
                     (let [ranked (sort-by :distance all-distances)
                           best   (:distance (first ranked))]
                       (->> ranked
                            ;; near misses only: one or two assertions away
                            (filter #(<= (:distance %) (+ best 2)))
                            (take 4)
                            (mapv (fn [{:keys [type missing extra-prohibited extra-unrequired
                                               param-mismatches position-unmet]}]
                                    (let [wanted (get-in classifications [type :requires-position])]
                                      (cond->
                                        {:type type
                                         :description (get-in classifications [type :description])
                                         :level (get-in classifications [type :level])
                                         :to-add (vec (sort missing))
                                         :to-remove (vec (sort (clojure.set/union extra-prohibited
                                                                                  extra-unrequired)))
                                         :parameters-to-fix param-mismatches}
                                        ;; The assertions can all be present and the
                                        ;; classification still be out of reach, because
                                        ;; what the thing IS has not been established.
                                        ;; This is the case a student cannot wave away:
                                        ;; you do not get to call it inventory, you have
                                        ;; to have said what makes it inventory.
                                        position-unmet
                                        (assoc :position-needed
                                               (into {} (for [[code pos] wanted]
                                                          [code pos]))
                                               :position-message
                                               (str "Your assertions fit, but nothing in your record makes "
                                                    "this "
                                                    (case (first (vals wanted))
                                                      :capital "a productive asset -- say what it allows the business to do"
                                                      :raw-materials "an input -- the business needs a capacity that consumes it, or an expectation of selling it"
                                                      :finished-goods "something ready to sell"
                                                      :work-in-process "something between stages"
                                                      (str (name (first (vals wanted)))))
                                                    ".")))))))))]

    ;; Build assertion linkages for all assertions
    (let [linkages (build-assertion-linkages assertions-map)
          ;; When multiple exact matches, prefer the most specific one (most required-parameters)
          best-exact-match (when (seq exact-matches)
                            (first (sort-by
                                    (fn [class-key]
                                      (let [req-params (get-in classifications [class-key :required-parameters])]
                                        ;; Negative for descending sort - more params = more specific
                                        (- (reduce + 0 (map (comp count val) req-params)))))
                                    exact-matches)))]
      {:exact-matches exact-matches
       :closest closest
       :assertion-linkages linkages
       :feedback (cond
                   (seq exact-matches)
                   (let [;; Two classifications can both fit exactly -- an
                         ;; equipment purchase that says what the printer is
                         ;; for matches both the plain purchase and the
                         ;; capability acquisition. If the one this problem
                         ;; asked for is among the exact matches, the student
                         ;; has said everything it requires and nothing it
                         ;; forbids, and is right.
                         match-key (if (and correct-classification
                                            (some #{correct-classification} exact-matches))
                                     correct-classification
                                     best-exact-match)
                         classification (get classifications match-key)
                         ;; Check if this is the correct classification
                         is-correct-match (or (nil? correct-classification)
                                             (= match-key correct-classification))
                         status (if is-correct-match :correct :incorrect)
                         ;; Augment journal entry with quantities from student's parameters
                         augmented-classification (update classification :journal-entry
                                                          augment-journal-entry assertions-map context)]
                     {:status status
                      :message (if is-correct-match
                                 (str "Correct! This is: " (:description classification))
                                 (str "Your assertions describe: " (:description classification)
                                      " But that's not what this transaction is. Re-read the narrative."))
                      ;; Include classification for both correct and incorrect (for detailed feedback)
                      :classification augmented-classification
                      :assertion-linkages linkages
                      ;; For incorrect answers, also include what the correct answer would be
                      :correct-classification (when (and (not is-correct-match) correct-classification)
                                               (let [correct-class (get classifications correct-classification)]
                                                 {:type correct-classification
                                                  :description (:description correct-class)
                                                  :journal-entry (:journal-entry correct-class)}))
                      ;; What each nearby classification would require.
                      :candidates candidates
                      :hints (when (not is-correct-match)
                               (let [matched-desc (:description classification)
                                     correct-desc (get-in classifications [correct-classification :description])]
                                 (into [(str "Your assertions describe: " matched-desc)
                                        (str "But this transaction is: " correct-desc)]
                                       ;; Say what separates the two, as the
                                       ;; near-miss branch does; the generic
                                       ;; line alone left a printer-on-credit
                                       ;; student with nothing to act on.
                                       (let [specific (format-hints (generate-dynamic-hints assertions-map correct-classification context))]
                                         (if (seq specific)
                                           specific
                                           ["Check what the entity is providing vs. receiving."])))))})

                   closest
                   (let [closest-classification (get classifications (:type closest))
                         closest-desc (:description closest-classification)
                         correct-class (when correct-classification
                                        (get classifications correct-classification))
                         correct-desc (when correct-class (:description correct-class))
                         ;; Generate parameter-level hints against correct classification
                         hint-data (generate-dynamic-hints assertions-map
                                                           (or correct-classification (:type closest))
                                                           context)
                         param-hints (format-hints hint-data)
                         ;; Augment closest classification with quantities for JE display
                         augmented-closest (update closest-classification :journal-entry
                                                   augment-journal-entry assertions-map context)
                         ;; Build narrative hints similar to exact-match style
                         narrative-hints (if (and correct-classification
                                                  (not= (:type closest) correct-classification))
                                          [(str "Your assertions are closest to: " closest-desc)
                                           (str "But this transaction is: " correct-desc)]
                                          [(str "Your assertions are closest to: " closest-desc)])
                         ;; Combine narrative with parameter-specific hints
                         all-hints (into narrative-hints param-hints)]
                     {:status :incorrect
                      :message (first narrative-hints)
                      ;; Include classification for JE display (what student's assertions describe)
                      :classification augmented-closest
                      :assertion-linkages linkages
                      ;; Include correct classification for JE comparison
                      :correct-classification (when correct-class
                                               {:type correct-classification
                                                :description correct-desc
                                                :journal-entry (:journal-entry correct-class)})
                      ;; What each nearby classification would require.
                      ;; The point is not to hand over the nearest guess
                      ;; but to show what separates the options, so the
                      ;; student asserts the difference rather than
                      ;; asserting the conclusion.
                      :candidates candidates
                      :hints all-hints})

                   :else
                   {:status :indeterminate
                    :message (if (seq candidates)
                               (str "These assertions do not yet say what this is. "
                                    "Several classifications are within reach -- "
                                    "add what distinguishes the one you mean.")
                               "Unable to classify with current assertions. Try reviewing the transaction.")
                    :candidates candidates})})))

;; Problem generation - using research assertions
(def transaction-templates
  {:cash-inventory-purchase
   {:narrative-template "On {date}, {company} purchases {quantity} {inventory-type} from {vendor} for ${amount} cash, {purpose}."
    :narrative-templates ["On {date}, {company} purchases {quantity} {inventory-type} from {vendor} for ${amount} cash, {purpose}."
                          "{vendor}'s delivery arrives on {date}: {quantity} {inventory-type}, {purpose}. {company} pays the ${amount} on the spot."
                          "{company} restocks. On {date} it buys {quantity} {inventory-type} from {vendor} for ${amount} in cash, {purpose}."]
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :receives {:unit "physical-unit" :physical-item :physical-item :quantity :quantity}
                          :has-counterparty {:name :vendor}
                          ;; What they are for. Rewritten for a shop that
                          ;; sells them on -- see generate-problem.
                          :allows {:action "consumes" :creates-item "printed-tshirts"}}
    :correct-classification :cash-inventory-purchase
    :level 0
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :inventory-type ["blank t-shirts" "ink cartridges"]
                :physical-item ["blank-tshirts" "ink-cartridges"]  ;; Maps to account via physical-item-accounts
                :confidence :student-input
                :vendor ["PrintSupplyCo" "TextileDirect" "InkMasters"]
                :quantity [20 50 100]
                :amount [100 250 500 1000]}}

   :cash-equipment-purchase
   ;; The classification requires `allows` (a printer is equipment only
   ;; because the record says what it is for), so the answer key must
   ;; carry it and the narrative must give the student grounds to say it.
   ;; Without both, the drill served a problem its own key could not pass.
   {:narrative-template "On {date}, {company} purchases {equipment-type} from {vendor} for ${amount} cash, to print designs on blank t-shirts with ink."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :receives {:unit "physical-unit" :physical-item "t-shirt-printer" :quantity 1}
                          :allows {:consumes-items ["blank-tshirts" "ink-cartridges"] :creates-item "printed-tshirts"}
                          :has-counterparty {:name :vendor}}
    :correct-classification :cash-equipment-purchase
    :level 0
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :equipment-type ["a T-shirt Printer"]
                :vendor ["PrinterWorld" "EquipmentDirect" "BusinessSupply"]
                :amount [3000]}}

   :cash-design-purchase
   {:narrative-template "On {date}, {company} pays {vendor} ${amount} for a logo design, {design-name}, that it will print on its blank t-shirts."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          ;; A right, not a thing. The denomination is the
                          ;; assertion that says so, and it is what makes
                          ;; the entry book to an intangible rather than to
                          ;; equipment -- the same `allows` sits on both.
                          :receives {:unit "intellectual-property" :physical-item "logo-design" :variety :design :quantity 1}
                          ;; It allows printing ITS variety, not printed
                          ;; shirts in general: that is the printer's.
                          :allows {:consumes-items ["blank-tshirts" "ink-cartridges"] :creates-item "printed-tshirts"
                                   :creates-variety :design}
                          :has-counterparty {:name :vendor}}
    :correct-classification :design-purchase
    ;; Intangibles are Topic 7 in ACCT 2101 -- after merchandising,
    ;; inventories and receivables -- and are taught at "identify the
    ;; basic issues" depth. Level 0 put them before the first cash sale.
    ;; Their own lesson, Intellectual Property, after plain production.
    :level 3
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :vendor ["Ada Okafor, designer" "Pixel & Thread Studio" "a freelance illustrator"]
                :amount [300 400 500]
                ;; Paired with each other (five long), and with nothing else.
                :design (mapv first design-names)
                :design-name (mapv second design-names)}}

   :cash-service-purchase
   {:narrative-template "On {date}, {company} pays {vendor} ${amount} to {service}."
    :narrative-templates ["On {date}, {company} pays {vendor} ${amount} to {service}."
                          "{vendor} came out on {date} to {service}. {company} paid the ${amount} bill in cash."]
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :receives {:unit "service-unit" :quantity 1}
                          :has-counterparty {:name :vendor}}
    :correct-classification :service-purchase
    :level 0
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :vendor ["PrinterWorld" "QuickFix Repairs" "the landlord's electrician"]
                :service ["service its printer" "repair a jammed print head" "rewire the shop's lighting"]
                :amount [60 90 150]}}

   :cash-sale
   {:narrative-template "On {date}, {company} sells {quantity} {product} to {customer} for ${amount} cash."
    :narrative-templates ["On {date}, {company} sells {quantity} {product} to {customer} for ${amount} cash."
                          "{customer} comes by on {date} and takes {quantity} {product}, paying {company} ${amount} in cash."]
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "physical-unit" :physical-item "printed-tshirts" :quantity :quantity}
                          :receives {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :customer}}
    :correct-classification :cash-sale
    ;; Level 0, not 3: the walkthrough ends on a cash sale, and cohort c8's
    ;; traditional learner could not reproduce one at the post-test having
    ;; never been drilled on it. The practice company's record supplies
    ;; the goods and their cost, so nothing here needs a later level.
    :level 0
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :customer ["LocalSportsTeam" "CampusBoutique" "EventPlannersCo"]
                :quantity [10 25 50]
                :amount [250 625 1250]
                :cogs [100 250 500]}}  ;; Cost of goods sold (paired with quantity)

   :credit-inventory-purchase
   {:narrative-template "On {date}, {company} takes delivery of {quantity} {inventory-type} from {vendor}, {purpose}. {company} agrees to pay ${amount} within {days} days."
    :required-assertions {:has-date {:date :date}
                          :receives {:unit "physical-unit" :physical-item :physical-item :quantity :quantity}
                          :has-counterparty {:name :vendor}
                          ;; The purchase creates an obligation for SP to pay
                          :requires {:action "provides" :unit "monetary-unit" :quantity :amount :due-date :due-date}
                          ;; And says what the goods are for, which buying
                          ;; on credit does not change.
                          :allows {:action "consumes" :creates-item "printed-tshirts"}}
    :correct-classification :inventory-purchase-on-credit
    :level 1
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :inventory-type ["blank t-shirts" "ink cartridges"]
                :physical-item ["blank-tshirts" "ink-cartridges"]
                :confidence :student-input
                :vendor ["PrintSupplyCo" "TextileDirect" "InkMasters"]
                :quantity [20 50 100]
                :amount [100 250 500 1000]
                :days [30 60 90]
                ;; Due date derived from date + days
                :due-date :calculated}}

   :credit-equipment-purchase
   {:narrative-template "On {date}, {company} takes delivery of {equipment-type} from {vendor}, to print designs on blank t-shirts with ink. {company} agrees to pay ${amount} within {days} days."
    :required-assertions {:has-date {:date :date}
                          :receives {:unit "physical-unit" :physical-item "t-shirt-printer" :quantity 1}
                          :allows {:consumes-items ["blank-tshirts" "ink-cartridges"] :creates-item "printed-tshirts"}
                          :has-counterparty {:name :vendor}
                          ;; The purchase creates an obligation for SP to pay
                          :requires {:action "provides" :unit "monetary-unit" :quantity :amount :due-date :due-date}}
    :correct-classification :equipment-purchase-on-credit
    :level 1
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :equipment-type ["a T-shirt Printer"]
                :vendor ["PrinterWorld" "EquipmentDirect" "BusinessSupply"]
                :amount [3000]
                :days [30 60 90]
                ;; Due date derived from date + days
                :due-date :calculated}}

   :credit-sale
   {:narrative-template "On {date}, {company} sells {quantity} {product} to {customer}. {customer} agrees to pay ${amount} within {days} days."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "physical-unit" :physical-item "printed-tshirts" :quantity :quantity}
                          :has-counterparty {:name :customer}
                          ;; The sale creates a legal obligation for payment:
                          ;; the business is to receive it.
                          :requires {:action "receives" :unit "monetary-unit" :quantity :amount :due-date :due-date}
                          ;; Our assessment of collection probability - student must think about this
                          :expects {:confidence :confidence}}
    :correct-classification :sale-on-credit
    :level 1  ;; Moved to level 1 since requires/expects are now level 1
    ;; Customer context for confidence decisions
    :show-customer-context true
    :customer-context-field :customer
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :customer ["LocalSportsTeam" "CampusBoutique" "EventPlannersCo" "RegionalRetailer"]
                :quantity [10 25 50]
                :amount [250 625 1250]
                :cogs [100 250 500]
                :days [30 60 90]
                ;; Due date derived from date + days (will be calculated)
                :due-date :calculated
                ;; Confidence is student-entered, but we provide context
                :confidence :student-input}
    ;; Customer profiles for context generation (consistent across transactions)
    :customer-profiles {"LocalSportsTeam" {:history-rate 92 :total-orders 24 :industry-avg 85}
                        "CampusBoutique" {:history-rate 78 :total-orders 15 :industry-avg 82}
                        "EventPlannersCo" {:history-rate 95 :total-orders 31 :industry-avg 88}
                        "RegionalRetailer" {:history-rate 65 :total-orders 8 :industry-avg 75}}}

   :prepayment
   {:narrative-template "On {date}, {company} is paid ${amount} in advance by {customer} for {quantity} printed t-shirts. {company} must deliver them within {days} days."
    :narrative-templates ["On {date}, {company} is paid ${amount} in advance by {customer} for {quantity} printed t-shirts. {company} must deliver them within {days} days."
                          "{customer} pays {company} ${amount} up front on {date} for an order of {quantity} printed t-shirts, to be delivered within {days} days."]
    :required-assertions {:has-date {:date :date}
                          :receives {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :customer}
                          ;; The business must provide the shirts later
                          :requires {:action "provides" :unit "physical-unit" :physical-item "printed-tshirts" :quantity :quantity :due-date :due-date}}
    :correct-classification :deferred-revenue
    :level 1
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :customer ["Customer-A" "RetailStore-X" "CorporateClient-001"]
                ;; An order a two-person shop could actually fill, priced
                ;; at what a printed shirt sells for. It used to run to a
                ;; thousand shirts at $10 each.
                :quantity [20 40 60 100]
                :days [30 60 90 180]
                ;; Due date derived from date + days
                :due-date :calculated}}

   :prepaid-expense-transaction
   {:narrative-template "On {date}, {company} pays ${amount} to {vendor} for {service} covering the next {months} months."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :vendor}
                          ;; The vendor's promise to deliver, and SP's
                          ;; confidence that it will -- contractually bound,
                          ;; but delivering is still the vendor's doing.
                          :requires {:action "receives" :unit "service-unit"}
                          :expects {:action "receives" :unit "service-unit" :confidence :confidence}}
    :correct-classification :prepaid-expense
    :level 1
    ;; Vendor context - vendors are typically reliable
    :show-vendor-context true
    :vendor-context-field :vendor
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :vendor ["InsuranceCo" "Landlord" "ServiceProvider"]
                :service ["insurance coverage" "rent" "maintenance services"]
                ;; Priced by the month, so the total is the monthly figure
                ;; times the term. Drawn from unrelated arrays it produced
                ;; $12,000 of maintenance for a two-person shop above a
                ;; bakery, and the same shop's own record prices a year of
                ;; the same thing at $900-$1,500.
                ;; Paired with the vendor and the service, so the rent is
                ;; a rent and the maintenance is maintenance.
                :monthly [100 750 125]
                ;; Four entries, so the term does NOT pair with the three
                ;; above and every service can run for any of them.
                :months [3 6 12 12]
                :due-date :calculated
                ;; Confidence - student input, but vendors typically reliable (suggest high)
                :confidence :student-input}
    ;; Vendor profiles - generally high reliability
    :vendor-profiles {"InsuranceCo" {:reliability-rate 98 :years-in-business 45 :industry-avg 96}
                      "Landlord" {:reliability-rate 99 :years-in-business 12 :industry-avg 95}
                      "ServiceProvider" {:reliability-rate 92 :years-in-business 8 :industry-avg 90}}}

   ;; ==================== Level 2: Transformation Templates ====================
   ;; Key teaching point: Transformations have NO counterparty - internal processes
   ;; Detailed production templates use specific assertions with costs for JE derivation

   :production-tshirt-printing
   {:narrative-template "On {date}, {company} prints {quantity} t-shirts using the following resources:
• {quantity} blank t-shirts from inventory @ ${tshirt-cost} each
• {ink-quantity} oz of ink @ ${ink-cost} per oz
• {labor-hours} hours of labor @ ${labor-rate}/hour
• The t-shirt printer (purchased earlier)

The printed t-shirts are now finished goods ready for sale."
    :required-assertions {:has-date {:date :date}
                          :consumes-inventory {:item "blank t-shirts" :quantity :quantity :unit-cost :tshirt-cost}
                          :consumes-supplies {:item "ink" :quantity :ink-quantity :unit-cost :ink-cost}
                          :consumes-labor {:hours :labor-hours :rate :labor-rate}
                          :is-allowed-by {:capacity "t-shirt-printer"}
                          :creates-finished-goods {:item "printed t-shirts" :quantity :quantity}}
    :correct-classification :production-full
    ;; Held back from the drill (2026-09-29): its own correct answer
    ;; derives an empty or unclassified entry -- written in a retired vocabulary (consumes-inventory, consumes-labor, creates-finished-goods) the sentence builder does not offer, so the answer cannot be stated. production-direct is its replacement.
    ;; Labor belongs to 2102 (decided 2026-09-29): costing labor into
    ;; product is managerial. Kept for that course, not served in 2101.
    :derivation-pending true
    :level 2
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :quantity [10 25 50]
                :tshirt-cost [4 5 6]
                :ink-quantity [5 10 25]      ;; oz of ink used
                :ink-cost [2 2.50 3]         ;; cost per oz
                :labor-hours [1 2 4]
                :labor-rate [15 18 20]}}

   :production-simple-printing
   {:narrative-template "On {date}, {company}'s production team prints {quantity} custom t-shirts:
• {quantity} blank t-shirts @ ${tshirt-cost} each
• {labor-hours} hours of labor @ ${labor-rate}/hour
• Using the t-shirt printer

The printed t-shirts are now finished goods ready for sale."
    :required-assertions {:has-date {:date :date}
                          :consumes-inventory {:item "blank t-shirts" :quantity :quantity :unit-cost :tshirt-cost}
                          :consumes-labor {:hours :labor-hours :rate :labor-rate}
                          :is-allowed-by {:capacity "t-shirt-printer"}
                          :creates-finished-goods {:item "printed t-shirts" :quantity :quantity}}
    :correct-classification :production-inventory-labor
    ;; Held back from the drill (2026-09-29): its own correct answer
    ;; derives an empty or unclassified entry -- the same retired vocabulary as production-tshirt-printing.
    ;; Labor belongs to 2102 (decided 2026-09-29): costing labor into
    ;; product is managerial. Kept for that course, not served in 2101.
    :derivation-pending true
    :level 2
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :quantity [10 25 50 100]
                :tshirt-cost [4 5 6]
                :labor-hours [1 2 3 4]
                :labor-rate [15 18 20]}}

   ;; Simpler templates using generic assertions (for introductory problems)
   :production-direct
   {:narrative-template "On {date}, {company} uses {quantity-consumed} blank t-shirts and {ink-consumed} ink cartridges to produce {quantity-produced} printed t-shirts.\n\nThe work is done on the t-shirt printer bought earlier."
    :required-assertions
   {:has-date {:date :date}
    ;; SP's recipe is blank shirts AND ink. The record should say so:
    ;; a transformation consumes everything it consumes.
    :consumes [{:unit "physical-unit" :physical-item "blank-tshirts" :quantity :quantity-consumed}
               {:unit "physical-unit" :physical-item "ink-cartridges" :quantity :ink-consumed}]
    :creates {:unit "physical-unit" :physical-item "printed-tshirts" :quantity :quantity-produced}
    :is-allowed-by {:capacity "t-shirt-printer"}},
    :correct-classification :production-direct
    :level 2
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :quantity-consumed [10 20 30 40]
                :ink-consumed [1 2]
                :product ["printed t-shirts" "custom t-shirts" "branded shirts"]}}

   ;; A design's variety: the printer AND the design allow it. The record
   ;; carries the design (:reads-record [:design]) and the problem names
   ;; it, read back from there.
   :design-variety-printing
   {:narrative-template "On {date}, {company} uses {quantity-consumed} blank t-shirts and {ink-consumed} ink cartridges to print {quantity-consumed} t-shirts with its {design-name} design.\n\nThe work is done on the t-shirt printer bought earlier."
    :required-assertions
    {:has-date {:date :date}
     :consumes [{:unit "physical-unit" :physical-item "blank-tshirts" :quantity :quantity-consumed}
                {:unit "physical-unit" :physical-item "ink-cartridges" :quantity :ink-consumed}]
     :creates {:unit "physical-unit" :physical-item "printed-tshirts" :variety :design :quantity :quantity-consumed}
     :is-allowed-by {:capacity ["Printer-001" "Design-001"]}}
    :correct-classification :production-direct
    :reads-record [:design]
    :level 3
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :quantity-consumed [10 20 30 40]
                :ink-consumed [1 2]}}

   :production-labor
   {:narrative-template "On {date}, {company}'s production staff spends {hours} hours operating the printing equipment, applying their labor to the manufacturing process."
    :required-assertions {:has-date {:date :date}
                          :consumes {:unit "effort-unit"}
                          :creates {:unit "physical-unit"}}
    :correct-classification :production-with-labor
    ;; Held back from the drill (2026-09-29): its own correct answer
    ;; derives an empty or unclassified entry -- its answer names units only, and no rule turns consumed effort into a wage owed; labor costed into product is closer to 2102 than 2101.
    ;; Labor belongs to 2102 (decided 2026-09-29): costing labor into
    ;; product is managerial. Kept for that course, not served in 2101.
    :derivation-pending true
    :level 2
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :hours [2 4 8 16 40]}}

   :supplies-used
   {:narrative-template "On {date}, {company} uses {supplies} during the printing process. They are used up in the printing."
    :required-assertions {:has-date {:date :date}
                          :consumes {:unit "physical-unit"}
                          :creates {:unit "physical-unit"}}
    :correct-classification :supplies-consumption
    ;; Held back from the drill (2026-09-29): its own correct answer
    ;; derives an empty or unclassified entry -- its answer names no items or quantities, so nothing can be placed or priced, and production-direct already teaches materials consumed into goods.
    :derivation-pending true
    :level 2
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :supplies ["ink cartridges" "specialty inks" "printing supplies" "packaging materials"]}}

   :design-creation
   {:narrative-template "On {date}, {company}'s designer, {designer}, spends {hours} hours creating a new {design-type}, {design-name}, for the upcoming product line, and is paid ${amount} for the work ({hours} hours at ${rate} an hour)."
    :required-assertions {:has-date {:date :date}
                          :has-counterparty {:name :designer}
                          :receives {:unit "effort-unit" :quantity :hours}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :creates {:unit "intellectual-property" :physical-item "logo-design" :variety :design :quantity 1}
                          :allows {:consumes-items ["blank-tshirts" "ink-cartridges"] :creates-item "printed-tshirts"
                                   :creates-variety :design}}
    :correct-classification :design-creation
    ;; Not taught in ACCT 2101: its material covers purchased intangibles
    ;; only (iCollege, 2026-10-08). Kept for Intermediate, where an
    ;; internally generated intangible is a callback to this lesson
    ;; (Matt, 2026-10-08).
    :held-for "Intermediate"
    :level 2
    ;; Paired: hours, rate and amount agree.
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14"]
                :hours [8 10 12 16 20]
                :rate [30 25 30 35 25]
                :amount [240 250 360 560 500]
                :designer ["Maya Ortiz" "Sam Lee" "Priya Nair" "Jordan Blake" "Alex Kim"]
                :design-type ["logo" "t-shirt design" "graphic design" "logo" "t-shirt design"]
                :design (mapv first design-names)
                :design-name (mapv second design-names)}}

   :service-creation
   {:narrative-template "On {date}, {company}'s team spends {hours} hours on {service} for a customer order."
    :required-assertions {:has-date {:date :date}
                          :consumes {:unit "effort-unit"}
                          :creates {:unit "service-output"}}
    :correct-classification :service-delivery
    ;; Held back from the drill (2026-09-29): its own correct answer
    ;; derives an empty or unclassified entry -- its answer names units only, and no rule turns consumed effort into a wage owed.
    ;; Labor belongs to 2102 (decided 2026-09-29): costing labor into
    ;; product is managerial. Kept for that course, not served in 2101.
    :derivation-pending true
    :level 2
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :hours [2 4 8 16]
                :service ["custom printing services" "design consultation" "rush order processing"]}}

   :capability-purchase
   {:narrative-template "On {date}, {company} purchases a T-shirt Printer from {vendor} for ${amount} cash, and will use it to print custom t-shirts."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :receives {:unit "physical-unit" :physical-item "t-shirt-printer"}
                          :has-counterparty {:name :vendor}
                          :allows {}}
    :correct-classification :capability-acquisition
    :level 2
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :vendor ["PrinterWorld" "EquipmentDirect" "BusinessSupply"]
                :amount [3000]}}

   ;; ==================== Level 4: Legal & Regulatory Templates ====================
   ;; Key teaching point: Business events exist within legal frameworks

   :ucc-sale
   {:narrative-template "On {date}, {company} sells {quantity} {product} to {customer} for ${amount}. This commercial transaction is conducted under the standard framework of the Uniform Commercial Code."
    ;; The goods and their price were unnamed, so nothing could be read
    ;; off the record: the entry came out as a bare debit to Cash with no
    ;; revenue and no cost beside it. It is a cash sale plus the law.
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "physical-unit" :physical-item "printed-tshirts" :quantity :quantity}
                          :receives {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :customer}
                          :is-allowed-by {:framework "ucc"}}
    :correct-classification :sale-under-ucc
    ;; Not taught in ACCT 2101: what a law allows or protects changes nothing
    ;; a 2101 entry shows, and organization costs are not in its material
    ;; (iCollege, 2026-10-08). Kept for Intermediate (Matt, 2026-10-08).
    :held-for "Intermediate"
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :customer ["RetailCo" "WholesaleBuyer" "CorporateClient"]
                :quantity [10 25 50]
                :amount [250 625 1250]
                :cogs [100 250 500]}}

   :hire-employee
   ;; A payday, not a hiring. The classification posts wages paid, and
   ;; "agreeing to pay $18/hour" is an agreement -- no money had moved, so
   ;; both lines came out unpriced. Hours and wage are paired with the
   ;; total, so the arithmetic in the narrative holds.
   {:narrative-template "On {date}, {company} pays {employee}, its {position}, ${amount} for {hours} hours' work at ${wage} an hour. Employment law sets the floor under that wage and mandates the payroll taxes withheld from it."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :receives {:unit "effort-unit" :quantity :hours}
                          :has-counterparty {:name :employee}
                          :is-allowed-by {:framework "employment-law"}
                          :is-required-by {:framework "employment-law"}}
    :correct-classification :employment-under-law
    ;; Not taught in ACCT 2101: what a law allows or protects changes nothing
    ;; a 2101 entry shows, and organization costs are not in its material
    ;; (iCollege, 2026-10-08). Kept for Intermediate (Matt, 2026-10-08).
    :held-for "Intermediate"
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :employee ["Alex" "Jordan" "Taylor" "Morgan"]
                :position ["production assistant" "designer" "sales associate" "warehouse worker"]
                :hours [20 30 40 40]
                :wage [15 18 20 25]
                :amount [300 540 800 1000]}}

   :copyright-design
   {:narrative-template "On {date}, {company}'s designer spends {hours} hours creating an original {design-type}. Copyright attaches to an original creative work from the moment it is made, with nothing to file."
    :required-assertions {:has-date {:date :date}
                          :consumes {:unit "effort-unit"}
                          :creates {:unit "intellectual-property"}
                          :is-protected-by {:framework "copyright"}}
    :correct-classification :copyright-protected-creation
    ;; Held back from the drill: the narrative gives hours but no rate, so
    ;; nothing in the event says what the design cost and the entry comes
    ;; out with no amounts at all. Pricing labor is the open question
    ;; behind production-with-labor and design-creation too -- the record
    ;; would have to carry a wage, from a hire the practice companies do
    ;; not yet make.
    :derivation-pending true
    ;; Not taught in ACCT 2101: what a law allows or protects changes nothing
    ;; a 2101 entry shows, and organization costs are not in its material
    ;; (iCollege, 2026-10-08). Kept for Intermediate (Matt, 2026-10-08).
    :held-for "Intermediate"
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :hours [8 16 24 40]
                :design-type ["t-shirt graphic" "logo design" "illustration" "pattern artwork"]}}

   :trademark-brand
   {:narrative-template "On {date}, {company} develops a distinctive {brand-element} for the company. {company} registers it as a trademark, so no one else in the trade may use it."
    :required-assertions {:has-date {:date :date}
                          :consumes {:unit "effort-unit"}
                          :creates {:unit "intellectual-property"}
                          :is-protected-by {:framework "trademark"}}
    :correct-classification :trademark-protected-brand
    ;; Same as the copyright design above: no rate, so no amounts.
    :derivation-pending true
    ;; Not taught in ACCT 2101: what a law allows or protects changes nothing
    ;; a 2101 entry shows, and organization costs are not in its material
    ;; (iCollege, 2026-10-08). Kept for Intermediate (Matt, 2026-10-08).
    :held-for "Intermediate"
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :brand-element ["company logo" "brand name" "product line name" "distinctive slogan"]}}

   :pay-taxes
   {:narrative-template "On {date}, {company} calculates and pays {tax-collector} ${amount} in {tax-type}, as the tax code demands. Failure to pay would bring penalties and interest."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :tax-collector}
                          :is-required-by {:framework "tax-code"}}
    :correct-classification :tax-required-filing
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :amount [500 1000 2500 5000 10000]
                ;; Income taxes only: the entry is Income Tax Expense. Sales
                ;; tax collected is a liability paid over, payroll taxes are
                ;; Payroll Tax Expense, and a franchise tax is not an income
                ;; tax (2026-10-08). Paired: who collects which.
                :tax-type ["quarterly estimated federal income taxes" "quarterly estimated state income taxes"]
                :tax-collector ["the IRS" "the state Department of Revenue"]}}

   :business-license
   {:narrative-template "On {date}, {company} pays {issuer} ${amount} for its {license-type}, which {authority} rules demand before it may trade at all."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :issuer}
                          :is-required-by {:framework "industry-regs"}}
    :correct-classification :regulatory-compliance
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                ;; Paired by position (all four lists are four long): each
                ;; license with the authority that issues it.
                :amount [100 250 500 1000]
                :license-type ["business license" "occupational license" "seller's permit" "zoning permit"]
                :authority ["city" "county" "state" "city"]
                :issuer ["the city" "the county" "the state" "the city"]}}

   :form-llc
   {:narrative-template "On {date}, {company} pays ${amount} to the state to form an LLC (Limited Liability Company). State business law makes this structure available, and it keeps the owner's personal assets out of reach of the business's creditors."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :is-allowed-by {:framework "state-business-law"}}
    :correct-classification :business-formation
    ;; Not taught in ACCT 2101: what a law allows or protects changes nothing
    ;; a 2101 entry shows, and organization costs are not in its material
    ;; (iCollege, 2026-10-08). Kept for Intermediate (Matt, 2026-10-08).
    :held-for "Intermediate"
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :amount [100 150 250 500]}}

   :contract-sale
   {:narrative-template "On {date}, {company} delivers {quantity} {product} to {customer} under a written contract for ${amount}, payable in {days} days. The contract is enforceable under contract law."
    ;; Payment in sixty days is a promise. The template asserted
    ;; `receives monetary` beside it, so the entry debited Cash the
    ;; business had not been given -- and left out the receivable, the
    ;; revenue and the cost. It is the Level 1 credit sale, plus the law
    ;; that makes the promise worth having.
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "physical-unit" :physical-item "printed-tshirts" :quantity :quantity}
                          :has-counterparty {:name :customer}
                          :requires {:action "receives" :unit "monetary-unit" :quantity :amount :due-date :due-date}
                          :expects {:action "receives" :unit "monetary-unit" :confidence :confidence}
                          :is-protected-by {:framework "contract-law"}}
    :correct-classification :contract-protected-agreement
    ;; Not taught in ACCT 2101: what a law allows or protects changes nothing
    ;; a 2101 entry shows, and organization costs are not in its material
    ;; (iCollege, 2026-10-08). Kept for Intermediate (Matt, 2026-10-08).
    :held-for "Intermediate"
    :level 4
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :customer ["MajorRetailer" "CorporateClient" "WholesaleBuyer"]
                :quantity [10 25 50]
                :amount [250 625 1250]
                :cogs [100 250 500]
                :days [30 60 90]
                :due-date :calculated
                :confidence :student-input}}

   ;; ==================== Level 5: Adjusting Entry Templates ====================
   ;; End-of-period adjustments to properly match revenues and expenses

   :record-depreciation
   ;; A year-end report over the record: the asset, its date, its cost
   ;; and its useful life are read off the event that brought it in, and
   ;; the report selects that event (REPORTS-AND-ADJUSTING.org).
   {:narrative-template "On December 31, {company} closes its books for 2026. The {asset} it bought on {asset-date} for ${cost} has a {years}-year useful life and no salvage value. Report the year's depreciation on it."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "expense" :basis "systematic-allocation" :source :asset-id}}
    :correct-classification :depreciation-expense
    :level 5
    :variables {:date ["2026-12-31"]}}

   :record-bad-debt
   ;; Who owes what, and how sure the company said it was, are read off
   ;; the record. The confidences multiplied here are the ones somebody
   ;; put on `expects` when the sale was made -- which is the argument
   ;; for recording them at all, finally landing.
   {:narrative-template "On {date}, {company} closes its books for the half-year. {count} customers still owe it ${ar-balance} between them, and some of that will not arrive. Estimate how much, and record it."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "expense" :basis "estimation"}}
    :correct-classification :bad-debt-expense
    :reads-record [:receivable]
    :level 5
    :variables {:date ["2026-01-31" "2026-02-28" "2026-03-31" "2026-04-30" "2026-05-31" "2026-06-30" "2026-07-31" "2026-08-31" "2026-09-30" "2026-10-31" "2026-11-30" "2026-12-31"]}}

   :accrue-wages
   {:narrative-template "On {date}, {company} has {days} days of unpaid wages for employees. Total wages earned but not yet paid amount to ${amount}. Payday is {payday}."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "expense" :basis "accrual"}
                          :requires {:action "provides" :unit "monetary-unit" :party "employees"}}
    :correct-classification :accrued-wages
    :level 5
    :variables {:date ["2026-01-31" "2026-02-28" "2026-03-31" "2026-04-30" "2026-05-31" "2026-06-30" "2026-07-31" "2026-08-31" "2026-09-30" "2026-10-31" "2026-11-30" "2026-12-31"]
                :days [2 3 4 5]
                :amount [400 600 800 1000]
                ;; Relative, so that a payday cannot fall before the date
                ;; of the accrual it is named in.
                :payday ["next Monday" "next Friday" "the fifth of next month"]}}

   :accrue-interest
   ;; Level 7, not 5: the note the interest accrues on is a note, and a
   ;; student met their first one here. The principal and the lender are
   ;; read off the record; the rate is a term of the note, stated the way
   ;; a useful life is stated.
   {:narrative-template "On {date}, {company} accrues a month of interest on the ${principal} it borrowed from {lender} on {loan-date}. The note runs at {rate}% a year, so a month of interest is ${interest}."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "expense" :basis "accrual"}
                          :requires {:action "provides" :unit "monetary-unit" :party "lender"}}
    :correct-classification :accrued-interest-expense
    :reads-record [:borrowing]
    :level 7
    :variables {:date ["2026-01-31" "2026-02-28" "2026-03-31" "2026-04-30" "2026-05-31" "2026-06-30" "2026-07-31" "2026-08-31" "2026-09-30" "2026-10-31" "2026-11-30" "2026-12-31"]
                :rate [6 8 12]}}

   :adjust-prepaid-expense
   ;; A year-end report over the record: the prepayment is the one in
   ;; the record, its term is read from the dates on it, and the report
   ;; selects it. The share is the months of the term that fell in the
   ;; year, which the working on the page states.
   {:narrative-template "On December 31, {company} closes its books for 2026. On {prepaid-date} it paid {vendor} ${total} for {months} months of {service}, and has recorded nothing about it since. Report the {service} expense for the year."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "expense" :basis "time-based" :source :prepaid-id}}
    :correct-classification :prepaid-expense-adjustment
    :reads-record [:prepaid]
    :level 5
    :variables {:date ["2026-12-31"]}}

   ;; Keeping a trade promise: a customer pays what it owed, the business
   ;; pays what it owed a supplier. Taught with fulfills, at Level 5. The
   ;; promise is the one in the record, and fulfills names it.
   :collect-receivable
   {:narrative-template "On {date}, {customer} pays {company} the ${amount} it owed for the printed t-shirts it bought on {sale-date}."
    :required-assertions {:has-date {:date :date}
                          :receives {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :customer}
                          :fulfills {:action "requires" :event :promise-id}}
    :correct-classification :receivable-collection
    :reads-record [:receivable]
    :level 5
    :variables {:date ["2026-03-01"]}}

   :pay-supplier
   {:narrative-template "On {date}, {company} pays {vendor} the ${amount} it owes for the ink cartridges delivered on {purchase-date}."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :vendor}
                          :fulfills {:action "requires" :event :promise-id}}
    :correct-classification :payable-payment
    :reads-record [:payable]
    :level 5
    :variables {:date ["2026-04-01"]}}

   :recognize-unearned-revenue
   ;; The advance being earned is the one in the record, and what has
   ;; been earned is the share of the order delivered -- both of which
   ;; the promise itself carries.
   {:narrative-template "On {date}, {company} delivers {delivered} of the {ordered} printed t-shirts {customer} paid ${total} for in advance on {advance-date}. That much of the advance has now been earned: ${earned}."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "revenue" :basis "earned" :amount :earned}
                          :fulfills {:action "requires" :event "Deposit-001/requires"}}
    :correct-classification :unearned-revenue-adjustment
    :reads-record [:advance]
    :level 5
    :variables {:date ["2026-03-10" "2026-03-15" "2026-03-20"]}}

   ;; ==================== Level 6: Equity Transaction Templates ====================
   ;; Owner investments, withdrawals, and dividends

   :owner-invests-cash
   {:narrative-template "On {date}, {owner} invests ${amount} cash into {company} in exchange for a {percent}% ownership interest in the company."
    :required-assertions {:has-date {:date :date}
                          :receives {:unit "monetary-unit" :quantity :amount}
                          :provides {:unit "ownership-units"}
                          :has-counterparty {:name :owner}}
    :correct-classification :owner-investment
    :level 6
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :owner ["Pat (Parent)" "Terry (Investor)" "Jordan (Partner)" "Alex (Founder)"]
                :amount [10000 20000 50000 100000]
                :percent [10 20 25 50]}}

   :issue-common-stock
   {:narrative-template "On {date}, {company} issues {shares} shares of common stock to {investor} for ${amount} cash. The stock has a par value of ${par-value} per share."
    :required-assertions {:has-date {:date :date}
                          :receives {:unit "monetary-unit" :quantity :amount}
                          :provides {:unit "ownership-units"}
                          :has-counterparty {:name :investor}}
    :correct-classification :stock-issuance
    :level 6
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :shares [100 500 1000 5000]
                :investor ["First Investor" "Venture Fund" "Angel Investor" "Private Equity"]
                :amount [1000 5000 10000 50000]
                :par-value [1 1 10 10]}}

   :declare-dividend
   {:narrative-template "On {date}, {company}'s Board of Directors declares a cash dividend of ${per-share} per share on {shares} outstanding shares. Total dividend payable is ${total}. Payment date is {due-date}."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "distribution" :basis "declared"}
                          :requires {:action "provides" :unit "monetary-unit" :quantity :total}}
    :correct-classification :dividend-declaration
    :level 6
    :variables {:date ["2026-01-15" "2026-02-15" "2026-03-15" "2026-04-15" "2026-05-15" "2026-06-15" "2026-07-15" "2026-08-15" "2026-09-15" "2026-10-15" "2026-11-15" "2026-12-15"]
                :per-share [0.25 0.50 1.00 0.10]
                :shares [1000 2000 5000 10000]
                :total [250 1000 5000 1000]
                ;; Paid after it is declared, not before: the payment date
                ;; used to be drawn from a list that ignored the declaration.
                :days [30 45 60]
                :due-date :calculated}}

   :pay-dividend
   {:narrative-template "On {date}, {company} pays the previously declared dividend of ${amount} to stockholders. This settles the dividend declared on {declaration-date}."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name "Stockholders"}
                          :fulfills {:action "requires" :event "Dividend-001/requires"}}
    :correct-classification :dividend-payment
    ;; The dividend paid is the one in the record, and fulfills names it.
    :reads-record [:declared]
    :level 6
    :variables {:date ["2026-01-01" "2026-02-01" "2026-03-01" "2026-04-01" "2026-05-01" "2026-06-01" "2026-07-01" "2026-08-01" "2026-09-01" "2026-10-01" "2026-11-01" "2026-12-01"]
                :amount [250 1000 5000 1000]
                :declaration-date ["January 15" "March 15" "June 15" "September 15"]}}

   :owner-withdraws-cash
   {:narrative-template "On {date}, {owner} withdraws ${amount} from {company} for personal use, giving up that much of their ownership interest in the business. This is recorded as an owner's draw against the owner's capital account."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :receives {:unit "ownership-units"}
                          :has-counterparty {:name :owner}}
    :correct-classification :owner-withdrawal
    ;; An owner's draw is a sole proprietor's; 2101's equity topic is
    ;; corporations (common stock, dividends). Not served (2026-10-08).
    :held-for "Sole proprietorships"
    :level 6
    :variables {:date ["2026-01-15" "2026-02-15" "2026-03-15" "2026-04-15" "2026-05-15" "2026-06-15" "2026-07-15" "2026-08-15" "2026-09-15" "2026-10-15" "2026-11-15" "2026-12-15"]
                :owner ["SP (Owner)" "Alex (Partner)" "Jordan (Partner)"]
                :amount [500 1000 2000 3000]}}

   ;; ==================== Level 7: Notes and Interest Templates ====================
   ;; Borrowing and lending with explicit interest

   :borrow-with-note
   {:narrative-template "On {date}, {company} borrows ${amount} from {lender} by signing a {months}-month note payable at {rate}% annual interest. Principal and interest are due at maturity."
    :required-assertions {:has-date {:date :date}
                          :receives {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :lender}
                          :requires {:action "provides" :unit "monetary-unit"}}
    :correct-classification :notes-payable-issuance
    :level 7
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-10" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :amount [5000 10000 20000 50000]
                :lender ["First National Bank" "City Credit Union" "Regional Bank" "SBA Lender"]
                :months [6 12 24 36]
                :due-date :calculated
                :rate [6 8 10 12]}}

   :repay-note-principal
   {:narrative-template "On {date}, {company} repays the ${amount} principal on its note payable to {lender}. The note matures today after {months} months."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :lender}
                          :fulfills {:action "requires" :event "Loan-001/requires"}}
    :correct-classification :notes-payable-payment
    :reads-record [:borrowing]
    :level 7
    :variables {:date ["2026-07-15" "2026-01-15" "2027-01-10" "2029-04-22"]
                :amount [5000 10000 20000 50000]
                :lender ["First National Bank" "City Credit Union" "Regional Bank" "SBA Lender"]
                :months [6 12 24 36]
                :due-date :calculated}}

   :pay-interest-on-note
   {:narrative-template "On {date}, {company} pays ${amount} interest to {lender} on its note payable. This payment covers the interest accrued during the past {period}."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :lender}
                          :fulfills {:action "requires" :event "Interest-001/requires"}}
    :correct-classification :interest-payment
    :reads-record [:accrued-interest]
    :level 7
    :variables {:date ["2026-04-15" "2026-07-15" "2026-10-15" "2027-01-15"]
                :amount [125 250 500 1500]
                :lender ["First National Bank" "City Credit Union" "Regional Bank" "SBA Lender"]
                :period ["quarter" "6 months" "quarter" "year"]}}

   :lend-with-note
   {:narrative-template "On {date}, {company} lends ${amount} to {borrower}, taking a {months}-month promissory note at {rate}% annual interest in return."
    :required-assertions {:has-date {:date :date}
                          :provides {:unit "monetary-unit" :quantity :amount}
                          :has-counterparty {:name :borrower}
                          ;; The borrower's promise, recorded as what SP is
                          ;; to receive -- the same shape a credit sale
                          ;; uses. What tells the two apart is that SP gave
                          ;; money here, not goods.
                          :requires {:action "receives" :unit "monetary-unit" :quantity :amount}
                          :expects {:confidence :confidence}}
    :correct-classification :notes-receivable-creation
    :level 7
    :variables {:date ["2026-01-08" "2026-02-03" "2026-03-19" "2026-04-22" "2026-05-14" "2026-06-05" "2026-07-17" "2026-08-11" "2026-09-23" "2026-10-07" "2026-11-18" "2026-12-02"]
                :amount [2000 5000 10000 25000]
                :borrower ["Trusted Supplier" "Business Partner" "Customer Inc." "Affiliate Co."]
                :months [3 6 12 24]
                :due-date :calculated
                :rate [6 8 10 12]
                :confidence [80 85 90 95]}}

   :accrue-interest-revenue
   {:narrative-template "On {date}, {company} accrues ${amount} of interest revenue on the ${principal} note receivable from {borrower}. The note carries {rate}% annual interest."
    :required-assertions {:has-date {:date :date}
                          :reports {:category "revenue" :basis "accrual"}
                          :requires {:action "receives" :unit "monetary-unit" :party "borrower"}}
    :correct-classification :interest-revenue-accrual
    :level 7
    :variables {:date ["2026-01-31" "2026-02-28" "2026-03-31" "2026-04-30" "2026-05-31" "2026-06-30" "2026-07-31" "2026-08-31" "2026-09-30" "2026-10-31" "2026-11-30" "2026-12-31"]
                :amount [10 42 83 250]
                :principal [2000 5000 10000 25000]
                :borrower ["Trusted Supplier" "Business Partner" "Customer Inc." "Affiliate Co."]
                :rate [6 8 10 12]}}})

(def month-names
  ["January" "February" "March" "April" "May" "June"
   "July" "August" "September" "October" "November" "December"])

(defn format-iso-date
  "Convert ISO date (2025-01-15) to readable format (January 15, 2025)."
  [iso-date]
  (if (and iso-date (re-matches #"\d{4}-\d{2}-\d{2}" iso-date))
    (let [[year month day] (clojure.string/split iso-date #"-")
          month-idx (dec (Integer/parseInt month))
          day-num (Integer/parseInt day)]
      (str (nth month-names month-idx) " " day-num ", " year))
    iso-date))

(defn- capitalize-first
  "Upper-case the opening letter, leaving the rest of the string alone.

   A template may begin with a variable, and a value is not always a
   proper noun -- \"the landlord's electrician\" is one of the vendors --
   so the sentence would otherwise open in lower case. `str/capitalize`
   is not the function wanted here: it downcases everything after the
   first character, which would flatten every company name in the
   sentence."
  [s]
  (if (seq s)
    (str (clojure.string/upper-case (subs s 0 1)) (subs s 1))
    s))

(def ^:private counted-nouns
  "Plural nouns a template counts. A count of one reads singular: a
   template that says {ink-consumed} ink cartridges is right for 2 and
   wrong for 1, and there is no third form."
  ["blank t-shirts" "printed t-shirts" "t-shirts" "ink cartridges" "cartridges"
   "shares" "hours" "days" "months" "years" "weeks"])

(defn- singular-ones
  "\"1 ink cartridges\" reads \"1 ink cartridge\"; \"1 blank t-shirts\" reads
   \"1 blank t-shirt\". Only the nouns the templates count, so nothing
   else in a sentence is touched."
  [s]
  (reduce (fn [s noun]
            (clojure.string/replace s (re-pattern (str "\\b1 " noun "\\b"))
                                    (str "1 " (subs noun 0 (dec (count noun))))))
          s counted-nouns))

(defn apply-template
  "Replace {variables} in template string with actual values.
   Dates in ISO format are converted to readable format."
  [template vars]
  (capitalize-first
   (singular-ones
    (reduce (fn [s [k v]]
              ;; Any date reads as a date. Narratives that point back into
              ;; the record name the day a thing was bought or paid for,
              ;; and those should not arrive as raw ISO beside a formatted
              ;; one in the same sentence.
              (let [date-key? (and (clojure.string/ends-with? (name k) "date")
                                   (string? v)
                                   (re-matches #"\d{4}-\d{2}-\d{2}" v))
                    display-value (if (or (= k :date) date-key?) (format-iso-date v) v)]
                (clojure.string/replace s (str "{" (name k) "}") (str display-value))))
            template
            ;; The Guided Year and the simulation are SP's own books.
            (merge {:company "SP"} vars)))))

(defn resolve-assertion-values
  "Resolve variable references in required-assertions.
   When a value is a keyword that matches a variable key, substitute it.
   Otherwise, keep the value as-is.
   Handles nested maps (assertions with multiple parameters)."
  [required-assertions vars]
  (letfn [(resolve-value [v]
            (if (and (keyword? v) (contains? vars v))
              (get vars v)
              v))
          (resolve-map [m]
            (into {} (for [[k v] m]
                       [k (cond
                            (map? v) (resolve-map v)
                            ;; A flow assertion may hold several flows:
                            ;; production consumes blank shirts AND ink.
                            (sequential? v) (mapv #(if (map? %) (resolve-map %) (resolve-value %)) v)
                            :else (resolve-value v))])))]
    (if (map? required-assertions)
      (into {} (for [[assertion-key assertion-params] required-assertions]
                 [assertion-key (cond
                                  (map? assertion-params) (resolve-map assertion-params)
                                  ;; Several flows under one assertion --
                                  ;; production consumes shirts AND ink.
                                  (sequential? assertion-params)
                                  (mapv #(if (map? %) (resolve-map %) (resolve-value %))
                                        assertion-params)
                                  :else (resolve-value assertion-params))]))
      ;; For set-based assertions (old format), return as-is
      required-assertions)))

(defn- select-paired-variables
  "Select variables with same-length arrays using the same index.
   This ensures correlated values like quantity/amount stay paired.
   Variables with unique lengths are selected independently."
  [variables]
  (let [;; Only option lists take part in pairing. A variable whose value
        ;; is a marker (:calculated, :student-input) is derived afterward
        ;; by resolve-derived-variables; counting it here threw, and every
        ;; template carrying a due date failed to generate at all.
        listed (filter (fn [[_k options]] (sequential? options)) variables)
        ;; Group variable keys by the length of their option arrays
        by-length (group-by (fn [[_k options]] (count options)) listed)
        ;; For each length group, pick a random index once and apply to all
        selected (for [[length vars-in-group] by-length
                       :let [idx (rand-int length)]]
                   (for [[k options] vars-in-group]
                     [k (nth options idx)]))]
    (into {} (apply concat selected))))

(defn- resolve-derived-variables
  "Fill in the variables a template marks rather than lists.

     :due-date   :calculated     the event date plus the chosen :days
     :confidence :student-input  the student supplies it; the answer key
                                 carries the counterparty's history rate
                                 from the template's profiles (85 when
                                 there is none), which is the figure the
                                 context panel invites them to use."
  [template vars]
  (reduce (fn [vars [k marker]]
            (case marker
              :calculated
              ;; Days when the template counts in days, months when it
              ;; counts in months (a prepaid's term, a note's), and thirty
              ;; days when it says neither.
              (assoc vars k (if-let [d (:date vars)]
                              (let [d (java.time.LocalDate/parse d)]
                                (str (cond (:days vars)   (.plusDays d (long (:days vars)))
                                           (:months vars) (.plusMonths d (long (:months vars)))
                                           :else          (.plusDays d 30))))
                              (:date vars)))
              :student-input
              (let [party (or (:customer vars) (:vendor vars))
                    profile (or (get-in template [:customer-profiles party])
                                (get-in template [:vendor-profiles party]))]
                (assoc vars k (or (:history-rate profile) (:reliability profile) 85)))
              vars))
          vars
          (remove (fn [[_k v]] (sequential? v)) (:variables template))))

(def practice-companies
  "Practice problems belong to other businesses, never to SP. Each problem
   is read against that company's own small record and nothing else, so
   nothing a student practices on carries over -- a mini-game before the
   real books, recognizable as such.

   Two kinds of business, on purpose. A printer holds blank shirts as an
   input; a shop that sells blank shirts on holds the very same item as
   finished goods. Nothing about the shirt decides that -- the record
   does -- and a student who has been getting shirts right by their name
   meets the case where the name is not enough."
  [{:name "Riverside Print Co." :kind :printer
    :blurb "Riverside Print Co. runs a small screen-printing shop by the river. It buys blank shirts and ink, prints designs on them, and sells the printed shirts."}
   {:name "Bold Ink Apparel" :kind :printer
    :blurb "Bold Ink Apparel prints band merchandise. Blank shirts and ink come in; printed shirts go out to the bands' fans."}
   {:name "Northside Tees" :kind :printer
    :blurb "Northside Tees is a two-person print shop above a bakery. It prints custom shirts for local events."}
   {:name "Maple Street Prints" :kind :printer
    :blurb "Maple Street Prints does school and club orders: blank shirts in, printed shirts out, one press."}
   {:name "Blue Heron Printing" :kind :printer
    :blurb "Blue Heron Printing prints nature designs on shirts and sells them at weekend markets."}
   {:name "Summit Screen Works" :kind :printer
    :blurb "Summit Screen Works prints shirts for hiking clubs. It owns one printer and buys its shirts and ink in bulk."}
   {:name "Campus Threads" :kind :reseller
    :blurb "Campus Threads buys plain blank t-shirts wholesale and sells them on to clubs and teams, as they are. It prints nothing and owns no press."}
   {:name "Harbor Line Shirts" :kind :reseller
    :blurb "Harbor Line Shirts is a wholesaler: it buys blank shirts by the box and sells them on to shops. It has never printed a shirt."}])

(defn- stock-of
  "A stock, as a record's event asserts it: having these goods allows
   providing them for money (goods for sale) or using them up (materials),
   the sum across events restricted by the batch's count."
  [action item n]
  (cond-> {:action action :unit "physical-unit" :physical-item item
           :is-restricted-by {:quantity n}}
    (= "provides" action) (assoc :receives {:unit "monetary-unit"})
    ;; materials say what they are to be made into, as a student's do
    (= "consumes" action) (assoc :creates-item "printed-tshirts")))

(defn- forecast
  "The expectation to sell a batch: a forecast only, at the catalog's
   price for these goods -- the one a generated sale is priced at, so a
   sale keeps it without a variance (Matt, 2026-12-03)."
  [item]
  {:action "provides" :unit "physical-unit" :physical-item item :confidence 95
   :receives {:unit "monetary-unit" :each (get-in physical-items [(keyword item) :sell-price])}})

(defn practice-backstory
  "A practice company's record: funded, a press that turns blank shirts
   and ink into printed shirts, materials bought at known prices, and a
   batch already printed. Every position and cost a practice problem needs
   is read off these events, the same way SP's are read off SP's.

   `needs` names the open promises the problem will read -- :receivable,
   :prepaid, :advance -- and the record carries those and no others. An
   adjusting entry has to have something to adjust, and a student asked
   to write off part of what customers owe must be able to see who owes
   it; equally, a Level 0 record should not be cluttered with promises
   the student has not been taught to read. Templates say what they need
   (:reads-record) rather than the record guessing."
  ([company] (practice-backstory company #{}))
  ([{:keys [name kind blurb] :as company} needs]
  (if (= kind :reseller)
    (let [shirt-cost (rand-nth [4 5])
          shirts     (rand-nth [100 150 200])
          sold       (rand-nth [30 40 50])
          ;; A second lot, bought later at a different price and
          ;; deliberately small. Which batch the goods came out of is
          ;; then a real question with a different answer in money, and
          ;; the small lot cannot always bear the sale -- so "enough of
          ;; it?" is a real question too.
          small      (rand-nth [10 15 20])
          small-cost (+ shirt-cost 2)]
      {:company name :kind :reseller :blurb blurb
       :sale-item "blank-tshirts"
       :events
       [{:has-identifier "Funding-001"
         :has-date {:date "2026-01-02"}
         :receives {:unit "monetary-unit" :quantity 15000}
         :provides {:unit "ownership-units" :quantity 100}
         :has-counterparty {:name "the owner"}}
        {:has-identifier "Shirts-001"
         :has-date {:date "2026-01-04"}
         :provides {:unit "monetary-unit" :quantity (* shirts shirt-cost)}
         :receives {:unit "physical-unit" :physical-item "blank-tshirts" :quantity shirts}
         ;; Bought to be sold on, and the shop says so as it buys. That
         ;; is what makes these merchandise, and it is true the day they
         ;; arrive rather than the day the first one leaves.
         :allows (stock-of "provides" "blank-tshirts" shirts)
         :expects (forecast "blank-tshirts")
         :has-counterparty {:name "TextileDirect"}}
        {:has-identifier "Sale-001"
         :has-date {:date "2026-01-06"}
         ;; Names the lot it drew on, as a student's sale now must. An
         ;; outflow that names no batch draws none down, so an unnamed
         ;; one here would leave the picker offering shirts this company
         ;; has already sold -- a history that binds the student and is
         ;; visibly wrong.
         :provides {:unit "physical-unit" :physical-item "blank-tshirts" :quantity sold
                    :from-event "Shirts-001"}
         :receives {:unit "monetary-unit" :quantity (* sold (get-in physical-items [:blank-tshirts :sell-price] 9))}
         :fulfills {:action "expects" :event "Shirts-001/expects"}
         :has-counterparty {:name "the chess club"}}
        {:has-identifier "Shirts-002"
         :has-date {:date "2026-01-08"}
         :provides {:unit "monetary-unit" :quantity (* small small-cost)}
         :receives {:unit "physical-unit" :physical-item "blank-tshirts" :quantity small}
         :allows (stock-of "provides" "blank-tshirts" small)
         :expects (forecast "blank-tshirts")
         :has-counterparty {:name "TextileDirect"}}]})
  ;; A blank shirt costs about what the catalog says it costs. It used
  ;; to range $3-$6, and with a sale price drawn from an unrelated array
  ;; the implied margin wandered from nothing to tenfold.
  (let [shirt-cost (rand-nth [4 5])
        shirts     (rand-nth [60 80 100 120])
        ink        (rand-nth [6 8 10])
        ;; Two printings, and at least twenty blank shirts left after
        ;; them: a production problem is drawn against this record, and
        ;; one was served as "uses 0 blank t-shirts" (2026-09-30) when a
        ;; sixty-shirt lot had all gone through the press.
        printed    (rand-nth (filterv #(<= (+ % 15 20) shirts) [20 30 40 50]))
        ;; The press costs a multiple of 360, so that a three-, five- or
        ;; ten-year life all divide into whole dollars a month: the
        ;; depreciation a student computes is then exactly the figure the
        ;; narrative quotes, with no rounding to argue about.
        press      (rand-nth [2160 2880 3600 4320])
        ;; A term of the purchase, as a note states its rate: the record
        ;; holds it, so a depreciation report can read it there.
        press-life (rand-nth [3 5 10])
        ;; A shirt leaves at twenty-five dollars, the price the sale
        ;; narratives already use.
        price      25
        ;; Paid ahead: a service bought for the year, priced by the month
        ;; so the adjustment divides exactly.
        [service vendor] (rand-nth [["insurance" "Cardinal Mutual"]
                                    ["rent" "the landlord"]
                                    ["maintenance" "PrinterWorld"]])
        monthly    (rand-nth [75 100 125])
        ;; A twelve-month term that starts partway through the year, so
        ;; the year's share of it is a real question (and the rest of it
        ;; is next year's).
        prepaid-from (rand-nth ["2026-01-05" "2026-03-01" "2026-04-01" "2026-07-01" "2026-10-01"])
        ;; Two cartridges print the batch and together cost as much as
        ;; one dollar a shirt, so a printed shirt costs a whole dollar
        ;; more than a blank one and the narrative can say so exactly.
        ink-cost   (/ printed 2)
        ;; A second printing run, smaller and costed differently: the
        ;; same two cartridges spread over fewer shirts, so a printed
        ;; shirt out of this batch is worth more than one out of the
        ;; first. Bounded by the blanks actually on hand -- the record
        ;; cannot print shirts it never bought.
        printed2   (min (rand-nth [15 20 25]) (- shirts printed 20))
        ;; Four customers who took shirts and have not paid, at different
        ;; confidences and -- as importantly -- at different ages. An
        ;; allowance is a sum over what is owed, and a sum of one teaches
        ;; nothing about which number moves it; an aged schedule needs the
        ;; classes to have something in them.
        owed1      (rand-nth [4 5 6])
        owed2      (rand-nth [3 4])
        owed3      (rand-nth [3 4])
        owed4      (rand-nth [4 5])
        conf1      (rand-nth [55 60 65])
        conf2      (rand-nth [70 75 80])
        conf3      (rand-nth [85 88 90])
        conf4      (rand-nth [92 95 97])
        ;; Money taken for shirts not yet made.
        ordered    (rand-nth [16 20 24])
        ;; Borrowed at founding. The principal is a multiple of 1,200, so
        ;; that six, eight or twelve per cent a year is whole dollars a
        ;; month and the interest a student accrues is the interest the
        ;; record implies.
        principal  (rand-nth [6000 9000 12000])
        ;; Events the record carries only when the problem reads them.
        promised
        (cond-> []
          (contains? needs :prepaid)
          (conj {:has-identifier "Prepaid-001"
                 :has-date {:date prepaid-from}
                 :provides {:unit "monetary-unit" :quantity (* 12 monthly)}
                 :requires {:action "receives" :unit "service-unit"
                            :service-item service
                            :due-date (str (.minusDays (.plusMonths (java.time.LocalDate/parse prepaid-from) 12) 1))}
                 :expects {:action "receives" :unit "service-unit" :confidence 99}
                 :has-counterparty {:name vendor}})
          (contains? needs :receivable)
          (into [{:has-identifier "CreditSale-001"
                  :has-date {:date "2026-01-20"}
                  :provides {:unit "physical-unit" :physical-item "printed-tshirts"
                             :quantity owed1 :from-event "Printing-001"}
                  :requires {:action "receives" :unit "monetary-unit"
                             :quantity (* owed1 price) :due-date "2026-02-19"}
                  :expects {:action "receives" :unit "monetary-unit" :confidence conf1}
                  :has-counterparty {:name "the chess club"}}
                 {:has-identifier "CreditSale-002"
                  :has-date {:date "2026-02-20"}
                  :provides {:unit "physical-unit" :physical-item "printed-tshirts"
                             :quantity owed2 :from-event "Printing-002"}
                  :requires {:action "receives" :unit "monetary-unit"
                             :quantity (* owed2 price) :due-date "2026-03-22"}
                  :expects {:action "receives" :unit "monetary-unit" :confidence conf2}
                  :has-counterparty {:name "Ridgeway Middle School"}}
                 ;; Later, and nearer: these two land in the younger
                 ;; classes of the aged schedule. The confidence rises
                 ;; with them, because a debt that is not yet late is one
                 ;; nobody has reason to doubt.
                 {:has-identifier "CreditSale-003"
                  :has-date {:date "2026-04-21"}
                  :provides {:unit "physical-unit" :physical-item "printed-tshirts"
                             :quantity owed3 :from-event "Printing-001"}
                  :requires {:action "receives" :unit "monetary-unit"
                             :quantity (* owed3 price) :due-date "2026-05-21"}
                  :expects {:action "receives" :unit "monetary-unit" :confidence conf3}
                  :has-counterparty {:name "Fairview Running Club"}}
                 {:has-identifier "CreditSale-004"
                  :has-date {:date "2026-06-08"}
                  :provides {:unit "physical-unit" :physical-item "printed-tshirts"
                             :quantity owed4 :from-event "Printing-001"}
                  :requires {:action "receives" :unit "monetary-unit"
                             :quantity (* owed4 price) :due-date "2026-07-08"}
                  :expects {:action "receives" :unit "monetary-unit" :confidence conf4}
                  :has-counterparty {:name "Delmar Coffee Roasters"}}])
          (or (contains? needs :borrowing) (contains? needs :accrued-interest))
          (conj {:has-identifier "Loan-001"
                 :has-date {:date "2026-01-02"}
                 :receives {:unit "monetary-unit" :quantity principal}
                 :requires {:action "provides" :unit "monetary-unit"
                            :quantity principal :due-date "2028-01-02"}
                 :has-counterparty {:name "the Grange Bank"}})
          (contains? needs :advance)
          (conj {:has-identifier "Deposit-001"
                 :has-date {:date "2026-02-01"}
                 :receives {:unit "monetary-unit" :quantity (* ordered price)}
                 :requires {:action "provides" :unit "physical-unit"
                            :physical-item "printed-tshirts" :quantity ordered
                            :due-date "2026-03-15"}
                 :has-counterparty {:name "LocalSportsTeam"}})
          ;; A quarter's interest on the loan, recognized at the quarter
          ;; end and still owed: an accrual is a promise like any other,
          ;; and paying it keeps that promise. Eight per cent on a
          ;; multiple of 1,200 is whole dollars.
          (contains? needs :accrued-interest)
          (conj {:has-identifier "Interest-001"
                 :has-date {:date "2026-03-31"}
                 :reports {:category "expense" :basis "accrual"
                           :amount (quot (* principal 8 3) 1200)}
                 :requires {:action "provides" :unit "monetary-unit"
                            :quantity (quot (* principal 8 3) 1200)
                            :due-date "2026-04-15" :party "lender"}})
          ;; Ink bought on account and not yet paid for: a trade debt, for
          ;; a payment to keep.
          (contains? needs :payable)
          (conj {:has-identifier "InkOnCredit-001"
                 :has-date {:date "2026-03-02"}
                 :receives {:unit "physical-unit" :physical-item "ink-cartridges" :quantity 4}
                 :requires {:action "provides" :unit "monetary-unit"
                            :quantity (* 4 ink-cost) :due-date "2026-04-01"}
                 :allows (stock-of "consumes" "ink-cartridges" 4)
                 :expects {:action "consumes" :physical-item "ink-cartridges"
                           :creates-item "printed-tshirts" :confidence 95}
                 :has-counterparty {:name "InkMasters"}})
          ;; A design bought earlier, which allows printing its variety.
          (contains? needs :design)
          (conj (let [[v nm] (rand-nth design-names)]
                  {:has-identifier "Design-001"
                   :has-date {:date "2026-01-06"}
                   :provides {:unit "monetary-unit" :quantity 400}
                   :receives {:unit "intellectual-property" :physical-item "logo-design" :variety v :quantity 1}
                   :allows {:consumes-items ["blank-tshirts" "ink-cartridges"] :creates-item "printed-tshirts"
                            :creates-variety v}
                   :has-counterparty {:name (str nm " Studio")}}))
          ;; The board declared a dividend and has not yet paid it. The
          ;; declaration is the promise; paying keeps it.
          (contains? needs :declared)
          (conj (let [dividend (rand-nth [300 500 1000])]
                  {:has-identifier "Dividend-001"
                   :has-date {:date "2026-03-15"}
                   :reports {:category "distribution" :basis "declared" :amount dividend}
                   :requires {:action "provides" :unit "monetary-unit"
                              :quantity dividend :due-date "2026-04-15"}})))]
    {:company name :kind :printer :blurb blurb
     :sale-item "printed-tshirts"
     :unit-costs {:blank-tshirts shirt-cost :ink-cartridges ink-cost}
     :events
     (vec (sort-by #(get-in % [:has-date :date])
       (concat promised
     [{:has-identifier "Funding-001"
       :has-date {:date "2026-01-02"}
       :receives {:unit "monetary-unit" :quantity 25000}
       :provides {:unit "ownership-units" :quantity 100}
       :has-counterparty {:name "the owner"}}
      {:has-identifier "Printer-001"
       :has-date {:date "2026-01-03"}
       :provides {:unit "monetary-unit" :quantity press}
       :receives {:unit "physical-unit" :physical-item "t-shirt-printer" :quantity 1}
       ;; What it allows, and until when: its useful life is a date
       ;; restriction on the allowance, which a depreciation report
       ;; reads (chain/useful-life). Nothing is expected back for it at
       ;; the end, so no salvage is asserted (Matt, 2026-12-03).
       :allows {:consumes-items ["blank-tshirts" "ink-cartridges"] :creates-item "printed-tshirts"
                :is-restricted-by {:date (str (+ 2026 press-life) "-01-03")}}
       :has-counterparty {:name "PrinterWorld"}}
      {:has-identifier "Shirts-001"
       :has-date {:date "2026-01-04"}
       :provides {:unit "monetary-unit" :quantity (* shirts shirt-cost)}
       :receives {:unit "physical-unit" :physical-item "blank-tshirts" :quantity shirts}
       ;; Bought to go through the press. The press's `allows` says the
       ;; same thing, but this says it where the intent actually is --
       ;; in the purchase -- so the shirts are raw materials without
       ;; anyone having to find the equipment event to prove it.
       :allows (stock-of "consumes" "blank-tshirts" shirts)
       :expects {:action "consumes" :physical-item "blank-tshirts"
                 :creates-item "printed-tshirts" :confidence 95}
       :has-counterparty {:name "TextileDirect"}}
      {:has-identifier "Ink-001"
       :has-date {:date "2026-01-04"}
       :provides {:unit "monetary-unit" :quantity (* ink ink-cost)}
       :receives {:unit "physical-unit" :physical-item "ink-cartridges" :quantity ink}
       :allows (stock-of "consumes" "ink-cartridges" ink)
       :expects {:action "consumes" :physical-item "ink-cartridges"
                 :creates-item "printed-tshirts" :confidence 95}
       :has-counterparty {:name "InkMasters"}}
      {:has-identifier "Printing-001"
       :has-date {:date "2026-01-05"}
       :consumes [{:unit "physical-unit" :physical-item "blank-tshirts" :quantity printed
                   :from-event "Shirts-001"}
                  {:unit "physical-unit" :physical-item "ink-cartridges" :quantity 2
                   :from-event "Ink-001"}]
       :creates {:unit "physical-unit" :physical-item "printed-tshirts" :quantity printed}
       ;; Printed to be sold: the batch allows its own provision and the
       ;; shop expects to use that, at its price for printed shirts.
       :allows (stock-of "provides" "printed-tshirts" printed)
       :expects (forecast "printed-tshirts")
       :is-allowed-by {:capacity "Printer-001"}}
      {:has-identifier "Printing-002"
       :has-date {:date "2026-02-11"}
       :consumes [{:unit "physical-unit" :physical-item "blank-tshirts" :quantity printed2
                   :from-event "Shirts-001"}
                  {:unit "physical-unit" :physical-item "ink-cartridges" :quantity 2
                   :from-event "Ink-001"}]
       :creates {:unit "physical-unit" :physical-item "printed-tshirts" :quantity printed2}
       :allows (stock-of "provides" "printed-tshirts" printed2)
       :expects (forecast "printed-tshirts")
       :is-allowed-by {:capacity "Printer-001"}}])))}))))

(defn- item-label
  "An item's name as prose, for a narrative rather than a dropdown."
  [item]
  (if-let [l (get-in physical-items [(keyword item) :label])]
    (clojure.string/lower-case l)
    (clojure.string/replace (str item) "-" " ")))

(defn- record-variables
  "Fit an adjusting entry's numbers to the company's own record.

   An adjusting entry is not a fresh exchange; it is a second look at
   something the record already says. So every figure in one of these
   narratives is read back out of the chain -- the press that is being
   depreciated is the press the company bought, and what it cost is what
   the record says it cost. The templates used to invent all of it, which
   left a student adjusting a $6,000 prepayment their company had never
   made, and the numbers the calculation builder wanted could not be
   found anywhere on the page.

   Templates that do not read the record are returned untouched."
  [vars backstory template-key]
  (let [events (:events backstory)]
    (case template-key

      ;; The design the record holds, by name.
      :design-variety-printing
      (if-let [v (some #(get-in % [:allows :creates-variety]) events)]
        (assoc vars :design v :design-name (chain/variety-name v))
        vars)

      ;; What depreciates is what the record calls capital: a thing that
      ;; enables production without being used up by it. That is the same
      ;; reading `inventory-position` makes, so the asset here cannot
      ;; disagree with the asset on the balance sheet.
      :record-depreciation
      (if-let [{:keys [id item date cost]} (first (chain/capital-assets events))]
        (let [ev    (first (filter #(= id (some-> (:has-identifier %) name)) events))
              years (or (:years (chain/useful-life ev)) (:years vars) 5)]
          (assoc vars :asset (item-label item)
                      :asset-id id
                      :asset-date date
                      :cost cost
                      :years years
                      :depreciation (long (Math/round (/ (double cost) years 12)))))
        vars)

      ;; The allowance is a query over what customers owe, and the
      ;; confidences it multiplies by are the ones somebody recorded when
      ;; the sale was made. That is the whole argument for putting a
      ;; number on `expects`, and it is worth the student seeing it land.
      ;; The narrative no longer lists the debts or names an answer. It
      ;; used to recite each customer and then state what the confidences
      ;; came to -- which settled the method before the student chose one,
      ;; and there are three. The aged schedule and the confidence table
      ;; are both on screen; the question is which reading to trust.
      ;;
      ;; The date is fixed at the half-year so the aged schedule actually
      ;; spans its classes: drawn from a month-end at random, every debt
      ;; fell in the same class about half the time.
      :record-bad-debt
      (let [rs (chain/promises-of events :receivable)]
        (if (seq rs)
          (assoc vars :date "2026-06-30"
                      :count (count rs)
                      :ar-balance (long (reduce + (map #(or (:amount %) 0) rs))))
          vars))

      ;; The term is not asserted and does not need to be: the record
      ;; says when the money went out and by when the service is owed.
      :adjust-prepaid-expense
      (if-let [p (first (chain/promises-of events :prepaid))]
        (let [months  (or (:months p) 12)
              total   (or (:amount p) 0)
              monthly (long (Math/round (/ (double total) months)))]
          (assoc vars :service (:item p)
                      :prepaid-id (chain/promise-event-id (:id p))
                      :vendor (:counterparty p)
                      :prepaid-date (:date p)
                      :total total
                      :months months
                      :monthly monthly))
        vars)

      ;; The note is the one the company borrowed on. The rate is not an
      ;; assertion and does not pretend to be: it is a term of the note,
      ;; stated the way a useful life is stated.
      :accrue-interest
      (if-let [b (first (chain/promises-of events :borrowing))]
        (let [rate (or (:rate vars) 8)
              principal (or (:amount b) 0)]
          (assoc vars :principal principal
                      :lender (:counterparty b)
                      :loan-date (:date b)
                      :rate rate
                      :interest (long (Math/round (/ (* principal (double rate)) 1200)))))
        vars)

      ;; A customer pays one of the debts the record says it owes; the
      ;; business pays the supplier it owes. Paid on the day it falls due.
      :collect-receivable
      (if-let [p (first (chain/promises-of events :receivable))]
        (assoc vars :amount (:amount p) :customer (:counterparty p)
                    :sale-date (:date p) :promise-id (:id p) :date (:due-date p))
        vars)

      :pay-supplier
      (if-let [p (first (chain/promises-of events :payable))]
        (assoc vars :amount (:amount p) :vendor (:counterparty p)
                    :purchase-date (:date p) :promise-id (:id p) :date (:due-date p))
        vars)

      ;; A payment keeps a promise the record holds, so its figures are
      ;; that promise's: what was declared, accrued or borrowed, to whom,
      ;; and when it falls due -- the day the payment is made.
      :pay-dividend
      (if-let [p (first (chain/promises-of events :declared))]
        (assoc vars :amount (:amount p) :declaration-date (:date p) :date (:due-date p))
        vars)

      :pay-interest-on-note
      (if-let [p (first (chain/promises-of events :accrued))]
        (assoc vars :amount (:amount p)
                    :lender (:counterparty (first (chain/promises-of events :borrowing)))
                    :period "quarter"
                    :date (:due-date p))
        vars)

      :repay-note-principal
      (if-let [b (first (chain/promises-of events :borrowing))]
        (assoc vars :amount (:amount b) :lender (:counterparty b)
                    :months (or (:months b) 24) :date (:due-date b))
        vars)

      ;; An advance is earned by delivering, so what has been earned is a
      ;; share of what was ordered -- both of which the promise carries.
      :recognize-unearned-revenue
      (if-let [a (first (chain/promises-of events :advance))]
        (let [ordered   (long (or (:quantity a) 0))
              total     (or (:amount a) 0)
              delivered (max 1 (quot ordered 2))]
          (if (pos? ordered)
            (assoc vars :customer (:counterparty a)
                        :total total
                        :ordered ordered
                        :delivered delivered
                        :advance-date (:date a)
                        :earned (long (Math/round (* total (/ (double delivered) ordered)))))
            vars))
        vars)

      vars)))

(defn- practice-variables
  "Fit a template's numbers to the practice company's record: you can only
   sell shirts the company has, and their cost is what its record says.
   Adds :company, :unit-cost and :cogs; leaves templates that do not touch
   stock alone."
  [vars backstory template-key]
  (let [vars     (record-variables vars backstory template-key)
        events   (:events backstory)
        held     (chain/on-hand events)
        basis    (cost/cost-basis events)
        item     (or (:sale-item backstory) "printed-tshirts")
        ;; The sale has to be costable out of ONE batch, not merely
        ;; covered by the total on hand: the goods that went out came
        ;; from somewhere, and a student asked to say where must have a
        ;; true answer available. Two lots of 20 and 15 hold 35 between
        ;; them and can bear a sale of 20, not of 25.
        biggest  (long (reduce max 0 (map :left (chain/batches events item))))
        printed  (min (long (get held item 0)) biggest)
        unit     (get-in basis [item :unit-cost])
        vars     (assoc vars :company (:company backstory)
                             :product (if (= item "blank-tshirts") "blank t-shirts" "printed t-shirts")
                             :sourced (if (= item "blank-tshirts") "bought" "printed")
                             :sale-item item)]
    (cond-> vars
      (and (:quantity vars) (:cogs vars) (pos? printed) unit)
      (as-> v (let [asked (long (:quantity v))
                    q     (min asked printed)
                    ;; What the goods sell for is the catalog's price for
                    ;; THESE goods, times how many went out. It used to be
                    ;; an array drawn independently of the quantity, so a
                    ;; sale clamped from fifty shirts to twenty kept the
                    ;; fifty-shirt money -- and blank shirts sold at the
                    ;; price of printed ones, in a shop whose own record
                    ;; showed it selling them for $9.
                    each  (or (get-in physical-items [(keyword item) :sell-price])
                              (when (and (:amount v) (pos? asked))
                                (/ (double (:amount v)) asked)))]
                (cond-> (assoc v :quantity q
                                 :unit-cost (long (Math/round (double unit)))
                                 :cogs (long (Math/round (* q (double unit)))))
                  each (assoc :amount (long (Math/round (* q (double each))))))))

      ;; A prepayment costs its monthly price times its term.
      (= :prepaid-expense-transaction template-key)
      (as-> v (assoc v :amount (* (long (:months v)) (long (:monthly v)))))

      ;; An advance is priced at what the shirts it is for will sell for.
      (= :prepayment template-key)
      (as-> v (assoc v :amount (* (long (:quantity v))
                                  (long (get-in physical-items [:printed-tshirts :sell-price] 25)))))

      ;; And what goods COST is the catalog's cost for them. A credit
      ;; purchase drew its amount from [100 250 500 1000] and its quantity
      ;; from [20 50 100] with nothing tying the two together, so fifty
      ;; shirts could arrive for $100 -- $2 each, in a record that prices
      ;; them at $5.
      (and (:quantity vars) (:physical-item vars) (not (:cogs vars)))
      (as-> v (if-let [each (get-in physical-items [(keyword (:physical-item v)) :unit-cost])]
                (assoc v :amount (long (Math/round (* (long (:quantity v)) (double each)))))
                v))
      (contains? vars :quantity-consumed)
      (as-> v (let [q (min (long (:quantity-consumed v)) (long (get held "blank-tshirts" 0)))]
                (assoc v :quantity-consumed q :quantity-produced q
                         :ink-consumed (min (long (or (:ink-consumed v) 1))
                                            (long (get held "ink-cartridges" 1)))))))))

(defn level-summary
  "What a level's problems produce: for each classification its servable
   templates teach, the description and the entry. For the check-in that
   closes a lesson -- read from the templates, so it cannot say a level
   teaches something its drill never serves."
  [level]
  (vec (for [k (distinct (mapcat (fn [[tk t]]
                                   (when (and (= level (:level t)) (not (:derivation-pending t)) (not (:held-for t)))
                                     ;; A reseller's problems carry the
                                     ;; merchandise classification instead
                                     ;; (generate-problem), so the level
                                     ;; serves both variants and the
                                     ;; summary should say so.
                                     (cond-> [(:correct-classification t)]
                                       (= tk :cash-inventory-purchase)   (conj :merchandise-purchase)
                                       (= tk :credit-inventory-purchase) (conj :merchandise-purchase-on-credit))))
                                 (sort-by key transaction-templates)))
             :let [c (get classifications k)
                   je (:journal-entry c)
                   je (cond (map? je) [je] (sequential? je) (filterv map? je) :else [])]]
         {:classification k
          :description (:description c)
          :entry (mapv #(select-keys % [:debit :credit :entry-label]) je)})))

(defn generate-problem
  "Generate a random problem at the specified level.
   Can generate forward (narrative -> assertions), reverse (journal entry -> assertions),
   or construct (narrative -> create journal entry) problems."
  [level & {:keys [problem-type show-assertions served missed below levels weights] :or {problem-type :forward show-assertions false}}]
  (let [available-templates (filter #(and (<= (:level (val %)) level)
                                          ;; A retention check looks back:
                                          ;; only patterns from before `below`.
                                          (or (nil? below) (< (:level (val %)) below))
                                          ;; ...or names the lessons it looks
                                          ;; back at, when their keys are not
                                          ;; their order.
                                          (or (empty? levels) (contains? (set levels) (:level (val %))))
                                          ;; Patterns whose entry cannot yet be
                                          ;; derived are not served. A problem
                                          ;; whose journal entry comes out empty
                                          ;; teaches the wrong thing about the
                                          ;; derivation, which is the point of
                                          ;; the exercise.
                                          (not (:derivation-pending (val %)))
                                          ;; Kept for a later course, not served in 2101.
                                          (not (:held-for (val %))))
                                   transaction-templates)
        ;; A streak can end a round before a pattern has come up at all,
        ;; and a fresh round could pass without meeting the pattern that
        ;; failed the last one. Prefer, in order: patterns the student
        ;; missed and has not met again this round; patterns not served
        ;; this round; then everything.
        ;; A missed pattern is owed until the client reports it got right
        ;; (the client drops it from :missed then). It comes back soon but
        ;; not as the very next problem: one other problem intervenes.
        last-served (some-> served last keyword)
        served (set (map keyword (or served [])))
        missed (set (map keyword (or missed [])))
        owed (filter #(and (contains? missed (key %)) (not= last-served (key %))) available-templates)
        unserved (remove #(contains? served (key %)) available-templates)
        ;; The level's own patterns before the ones inherited from below: a
        ;; five-streak covers five patterns, and at level 1 two of three c8
        ;; learners never met the credit sale.
        unserved-here (filter #(= level (:level (val %))) unserved)
        ;; A round may weight its patterns: Production is mostly
        ;; production, not the printer purchase that sets it up (Matt,
        ;; 2026-10-08). Every pattern still comes up once before weights
        ;; apply, since unserved ones are drawn first.
        weight-of (fn [[k _]] (double (or (get weights k) (get weights (name k)) 1)))
        pick (fn [pool]
               (let [pool (vec pool)
                     r (* (rand) (reduce + (map weight-of pool)))]
                 (loop [[t & more] pool acc 0.0]
                   (let [acc (+ acc (weight-of t))]
                     (if (or (< r acc) (empty? more)) t (recur more acc))))))
        [template-key template] (pick (cond (seq owed) owed
                                            (seq unserved-here) unserved-here
                                            (seq unserved) unserved
                                            :else available-templates))
        ;; Use indexed selection for same-length variable arrays to keep values paired
        ;; A reseller can only be handed problems that make sense for a
        ;; shop with no press: buying or selling its shirts, paying for a
        ;; service. About a third of those go to a reseller.
        reseller-ok? (contains? #{:cash-inventory-purchase :credit-inventory-purchase :cash-sale :credit-sale :cash-service-purchase} template-key)
        kind (if (and reseller-ok? (< (rand) 0.5)) :reseller :printer)
        ;; The record carries the open promises this template says it
        ;; reads, and no others: an adjusting entry must have something
        ;; to adjust, and a Level 0 record should not be cluttered with
        ;; promises the student has not been taught to read.
        backstory (practice-backstory (rand-nth (filterv #(= kind (:kind %)) practice-companies))
                                      (set (:reads-record template)))
        vars (-> (select-paired-variables (:variables template))
                 (as-> v (resolve-derived-variables template v))
                 ;; What a shop with no press buys, decided BEFORE the
                 ;; goods are priced. It used to be swapped in after, so
                 ;; a draw that picked ink cartridges and was rewritten
                 ;; to blank shirts kept the ink's price -- fifty shirts
                 ;; for $1,250, which is $25 each.
                 (as-> v (if (= kind :reseller)
                           (assoc v :inventory-type "blank t-shirts" :physical-item "blank-tshirts"
                                    :purpose "to sell on as they are")
                           v))
                 (practice-variables backstory template-key)
                 (as-> v (if (= kind :reseller)
                           v
                           (assoc v :purpose (if (= "ink-cartridges" (:physical-item v))
                                               "to print with"
                                               "to print on"))))
                 ;; A shop with no press does not pay for printer servicing
                 ;; (c8: a learner noticed, twice). Services fit the shop.
                 (as-> v (if (and (= kind :reseller) (= template-key :cash-service-purchase))
                           (let [[vendor service] (rand-nth [["the landlord's electrician" "rewire the shop's lighting"]
                                                             ["QuickFix Repairs" "fix the stockroom door"]
                                                             ["CleanSweep" "deep-clean the stockroom"]])]
                             (assoc v :vendor vendor :service service))
                           v)))
        ;; For a reseller the goods bought are merchandise, and what is
        ;; sold is blank shirts; the classification follows the chain.
        template (cond-> template
                   (and (= kind :reseller) (= template-key :cash-inventory-purchase))
                   (assoc :correct-classification :merchandise-purchase)
                   (and (= kind :reseller) (= template-key :credit-inventory-purchase))
                   (assoc :correct-classification :merchandise-purchase-on-credit)
                   ;; A shop expects to SELL what it buys, not to consume
                   ;; it. Same goods, same money, different purpose --
                   ;; which is the whole of what separates merchandise
                   ;; from raw materials.
                   (and (= kind :reseller)
                        (contains? #{:cash-inventory-purchase :credit-inventory-purchase} template-key))
                   (assoc-in [:required-assertions :allows] {:action "provides"})
                   ;; A practice production points at the company's printer event
                   ;; -- unless the template already names its events (a
                   ;; design's variety cites the printer AND the design).
                   (and (get-in template [:required-assertions :is-allowed-by])
                        (not (sequential? (get-in template [:required-assertions :is-allowed-by :capacity]))))
                   (assoc-in [:required-assertions :is-allowed-by :capacity] "Printer-001")
                   (and (= kind :reseller) (contains? #{:cash-sale :credit-sale} template-key))
                   (update :required-assertions assoc-in [:provides :physical-item] "blank-tshirts"))
        narrative (apply-template (rand-nth (or (:narrative-templates template)
                                                [(:narrative-template template)]))
                                  vars)
        classification (get classifications (:correct-classification template))

        ;; For reverse problems, create minimal context and inject amounts into journal entries
        context (when (= problem-type :reverse)
                  {:counterparty (or (:vendor vars) (:customer vars))
                   :date "Transaction date"})  ;; Could randomize dates later

        ;; Add amounts to journal entry for reverse problems
        journal-entry (when (= problem-type :reverse)
                        (let [amount (:amount vars)]
                          (if amount
                            (mapv (fn [entry]
                                   {:debit (str (:debit entry) " $" (format "%,d" amount))
                                    :credit (str (:credit entry) " $" (format "%,d" amount))})
                                 (:journal-entry classification))
                            (:journal-entry classification))))

        ;; Resolve variable references in required-assertions
        resolved-assertions (resolve-assertion-values (:required-assertions template) vars)

        base-problem {:id (str (random-uuid))
                      :template template-key
                      ;; Whose books, and their record. The client sends the
                      ;; record back with every derivation and answer, so the
                      ;; panel and the grader read the same paragraph.
                      :company (:company backstory)
                      :company-blurb (:blurb backstory)
                      :prior-events (:events backstory)
                      ;; The history behind a confidence figure: the UI shows
                      ;; it beside `expects`, and never had it before.
                      :customer-profiles (:customer-profiles template)
                      :vendor-profiles (:vendor-profiles template)
                      :correct-assertions resolved-assertions
                      :correct-classification (:correct-classification template)
                      :level level                        ; Student's current level
                      :template-level (:level template)   ; Template's difficulty level
                      :variables vars
                      :problem-type problem-type}]

    (cond
      (= problem-type :reverse)
      (assoc base-problem
             :journal-entry journal-entry
             :context context
             :narrative narrative)  ;; Store narrative for feedback display

      (= problem-type :construct)
      (assoc base-problem
             :narrative narrative
             :correct-journal-entry (:journal-entry classification)
             :correct-amount (:amount vars)
             :show-assertions? show-assertions
             :available-accounts (get-accounts-for-level level))

      :else  ;; forward
      (assoc base-problem
             :narrative narrative))))

(defn- strip-amount-from-account
  "Removes dollar amount from account name (e.g., 'Cash $1,500' -> 'Cash')."
  [account-str]
  (-> account-str
      (clojure.string/split #" \$")
      first
      clojure.string/trim))

(defn- classify-account-type
  "Determines the account type (asset, liability, revenue, expense) from account name."
  [account-name]
  (cond
    (re-find #"(?i)(cash|receivable|inventory|equipment|prepaid|asset)" account-name) :asset
    (re-find #"(?i)(payable|notes payable|liability)" account-name) :liability
    (re-find #"(?i)revenue" account-name) :revenue
    (re-find #"(?i)(expense|cost)" account-name) :expense
    :else :unknown))

(defn- explain-debit-effect
  "Explains what debiting an account means."
  [account-name account-type]
  (case account-type
    :asset (str "Debiting " account-name " would increase this asset")
    :liability (str "Debiting " account-name " would decrease this liability")
    :revenue (str "Debiting " account-name " would decrease revenue")
    :expense (str "Debiting " account-name " would increase this expense")
    (str "Debiting " account-name)))

(defn- explain-credit-effect
  "Explains what crediting an account means."
  [account-name account-type]
  (case account-type
    :asset (str "Crediting " account-name " would decrease this asset")
    :liability (str "Crediting " account-name " would increase this liability")
    :revenue (str "Crediting " account-name " would increase revenue")
    :expense (str "Crediting " account-name " would decrease this expense")
    (str "Crediting " account-name)))

(defn- generate-debit-hints
  "Generates specific hints for incorrect debit account selection."
  [student-account correct-account assertions]
  (let [student-type (classify-account-type student-account)
        correct-type (classify-account-type correct-account)
        hints [(str "You selected " student-account ". "
                   (explain-debit-effect student-account student-type) ".")]]
    (cond-> hints
      ;; If assertions show what entity receives
      (:receives assertions)
      (conj (let [unit (get-in assertions [:receives :unit])
                  physical-item (get-in assertions [:receives :physical-item])]
              (str "But the assertions show the entity receives "
                   (cond
                     (and (= unit "physical-unit") physical-item)
                     ;; Use physical-item-hint-label derived from physical-items
                     (physical-item-hint-label physical-item)
                     (= unit "physical-unit") "a physical asset"
                     (= unit "monetary-unit") "money (cash)"
                     :else "something")
                   ". What account represents what's being received?")))

      ;; If they selected revenue/expense for an exchange transaction
      (and (#{:revenue :expense} student-type)
           (:receives assertions)
           (:provides assertions))
      (conj "This is an exchange transaction (providing one thing for another), not a revenue or expense transaction."))))

(defn- generate-credit-hints
  "Generates specific hints for incorrect credit account selection."
  [student-account correct-account assertions]
  (let [student-type (classify-account-type student-account)
        correct-type (classify-account-type correct-account)
        hints [(str "You selected " student-account ". "
                   (explain-credit-effect student-account student-type) ".")]]
    (cond-> hints
      ;; If assertions show what entity provides
      (:provides assertions)
      (conj (let [unit (get-in assertions [:provides :unit])]
              (str "But the assertions show the entity provides "
                   (cond
                     (= unit "physical-unit") "a physical asset"
                     (= unit "monetary-unit") "money (cash)"
                     :else "something")
                   ". What account represents what's being given up?")))

      ;; If assertions show a future obligation is created
      (:requires assertions)
      (conj (let [action (get-in assertions [:requires :action])]
              (str "The assertions show this creates a future obligation"
                   (when action (str " to " (name action)))
                   ". What account represents owing something?")))

      ;; If they selected revenue but no revenue assertions
      (and (= student-type :revenue)
           (not (:expects assertions)))
      (conj "Revenue is typically credited when earning income, but check the assertions - is this an income-generating transaction?"))))

(defn validate-journal-entry
  "Validates student's constructed journal entry against correct answer.
   Returns {:correct? boolean :feedback string :status keyword}"
  [student-je correct-je-entries correct-assertions]
  (let [correct-entry (first correct-je-entries)  ;; Assume single-entry JEs for now
        correct-debit (strip-amount-from-account (:debit correct-entry))
        correct-credit (strip-amount-from-account (:credit correct-entry))
        student-debit (:debit-account student-je)
        student-credit (:credit-account student-je)
        student-amount (when-let [amt (:amount student-je)]
                        (if (string? amt) (Integer/parseInt amt) amt))
        correct-amount (:correct-amount student-je)]  ;; Passed from problem

    (cond
      (not= student-debit correct-debit)
      {:correct? false
       :status :incorrect
       :feedback (str "Debit account incorrect. You selected \"" student-debit
                     "\", but this transaction affects a different account on the debit side.")
       :hints (generate-debit-hints student-debit correct-debit correct-assertions)}

      (not= student-credit correct-credit)
      {:correct? false
       :status :incorrect
       :feedback (str "Credit account incorrect. You selected \"" student-credit
                     "\", but this transaction affects a different account on the credit side.")
       :hints (generate-credit-hints student-credit correct-credit correct-assertions)}

      (and student-amount correct-amount (not= student-amount correct-amount))
      {:correct? false
       :status :incorrect
       :feedback (str "Amount is incorrect. You entered $" student-amount
                     ", but the transaction amount is different.")
       :hints ["Check the narrative for the transaction amount."]}

      :else
      {:correct? true
       :status :correct
       :feedback "Correct! Your journal entry accurately records this transaction."
       :classification correct-entry})))
