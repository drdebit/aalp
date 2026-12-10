(ns assertive-app.views
  "Reagent components for the UI."
  (:require [reagent.core :as r]
            [clojure.string :as str]
            [assertive-app.state :as state]
            [assertive-app.api :as api]
            [assertive-app.tutorials :as tutorials]
            [assertive-app.episodes :as episodes]))

;; ==================== Journal-entry amount rendering ====================
;; The amount is a NUMBER on the entry, never part of the account string.
;; nil means the assertions do not price this line -- render it as
;; unknown rather than inventing a figure (the cost of goods sold lives
;; in the production events, not in the exchange being recorded).


;; Defined with the lessons, used earlier by the drill.
(declare lesson-title process-inline)

(defn je-amount-str
  [amount]
  (cond
    (number? amount) (str "$" (.toLocaleString amount "en-US"
                                               #js {:minimumFractionDigits 2
                                                    :maximumFractionDigits 2}))
    (string? amount) (str "$" amount)
    :else            "—"))

(defn je-amount
  "Amount cell for one journal-entry line."
  [amount]
  [:span.je-amount {:class (when (nil? amount) "je-amount-unknown")
                    :title (when (nil? amount)
                             "The selected assertions do not carry this amount.")}
   (je-amount-str amount)])

;; ==================== Authentication Components ====================

(defn login-view []
  (let [email-input (r/atom "")
        submitting? (r/atom false)]
    (fn []
      [:div.login-container
       [:div.login-box
        [:h1 "Assertive Accounting"]
        [:h2 "Learning Platform"]
        [:p.login-subtitle "Learn accounting through logical assertions"]
        (when-let [error (state/login-error)]
          [:div.login-error error])
        [:form.login-form
         {:on-submit (fn [e]
                       (.preventDefault e)
                       (when (and (seq @email-input) (not @submitting?))
                         (reset! submitting? true)
                         (api/login! @email-input)))}
         [:input.login-input
          {:type "email"
           :placeholder "Enter your email"
           :value @email-input
           :disabled @submitting?
           :on-change #(reset! email-input (.. % -target -value))}]
         [:button.login-button
          {:type "submit"
           :disabled (or (empty? @email-input) @submitting?)}
          (if @submitting? "Signing in..." "Sign In")]]
        [:p.login-note "Use your school email to track your progress"]]])))

;; ==================== Progress Components ====================

(defn progress-dot [filled?]
  [:span.progress-dot {:class (when filled? "filled")}])

(defn level-progress-bar [level]
  (let [progress (state/progress)
        ;; JSON keys become keywords like :0, :1 when parsed with keywords? true
        level-key (keyword (str level))
        level-stats (get-in progress [:level-stats level-key] {})
        correct-count (min 5 (:correct-count level-stats 0))
        unlocked-next? (:unlocked-next level-stats false)]
    [:div.level-progress
     [:span.level-label (str "L" level ":")]
     [:div.progress-dots
      (for [i (range 5)]
        ^{:key i}
        [progress-dot (< i correct-count)])]
     (when unlocked-next?
       [:span.unlock-badge "✓"])]))

(defn progress-panel []
  (let [unlocked (state/unlocked-levels)
        current (state/current-level)]
    [:div.progress-panel
     [:div.progress-levels
      ;; Every level that has a tutorial, so a level added to the ladder
      ;; shows up here without anyone remembering to widen a literal.
      (for [level (tutorials/all-levels)]
        ^{:key level}
        [:div.progress-level-row {:class (when (= level current) "current")}
         [level-progress-bar level]
         (when-not (contains? unlocked level)
           [:span.locked-icon "🔒"])])]]))

(defn user-header []
  (let [user (state/user)]
    [:div.user-header
     [:div.user-info
      [:span.user-email (:email user)]
      [progress-panel]]
     [:button.logout-button
      {:on-click #(api/logout!)}
      "Sign Out"]]))

;; ==================== Level Selector ====================

(defn level-selector []
  (let [current-level (state/current-level)
        current-problem-type (state/problem-type)
        unlocked (state/unlocked-levels)]
    [:div.level-selector
     [:label "Level: "]
     [:select {:value current-level
               :on-change #(let [new-level (js/parseInt (.. % -target -value))]
                            (when (contains? unlocked new-level)
                              (swap! state/app-state assoc :current-level new-level)
                              (api/fetch-assertions! new-level)
                              (api/fetch-problem! new-level)))}
      ;; Named from the tutorials, which are the curriculum. The list was
      ;; a hand-kept copy that stopped at 4 and disagreed with the
      ;; tutorial titles from 3 upwards.
      (for [level (tutorials/all-levels)]
        ^{:key (str "lvl-" level)}
        [:option {:value level :disabled (not (contains? unlocked level))}
         (str level " - " (or (some-> (get-in (tutorials/get-level-tutorial level) [:title])
                                      (str/replace #"^Level \d+: " ""))
                              "?")
              (when-not (contains? unlocked level) " 🔒"))])]
     [:label {:style {:margin-left "20px"}}
      "Mode: "]
     [:select {:value current-problem-type
               :on-change #(let [new-type (.. % -target -value)]
                            (swap! state/app-state assoc :problem-type new-type)
                            (state/clear-je-fields!)  ;; Clear JE fields when switching modes
                            (api/fetch-problem! current-level))}
      [:option {:value "forward"} "Forward (narrative → assertions)"]
      [:option {:value "reverse"} "Reverse (JE → assertions)"]
      [:option {:value "construct"} "Construct (create JE)"]]]))

;; ==================== Account-Assertion Hints for Construct View ====================

(def account-assertion-hints
  "Maps accounts to the assertions that typically link to them."
  {"Cash" {:debit "Receives (monetary-unit)" :credit "Provides (monetary-unit)"}
   "Inventory" {:debit "Receives (physical-unit, inventory)"}
   "Equipment" {:debit "Receives (physical-unit, equipment)"}
   "Accounts Payable" {:credit "Requires (provides monetary-unit)"}
   "Accounts Receivable" {:debit "Requires (receives monetary-unit)"}
   "Revenue" {:credit "Provides (physical-unit)"}
   "Service Revenue" {:credit "Provides (physical-unit)"}
   "Unearned Revenue" {:credit "Requires (provides physical-unit)"}
   "Prepaid Expense" {:debit "Requires (receives service-unit)"}
   "Prepaid Expense (Asset)" {:debit "Requires (receives service-unit)"}
   "Raw Materials" {:debit "Receives (physical-unit)"}
   "Work in Process" {:debit "Creates (physical-unit)"}
   "Finished Goods" {:debit "Creates (physical-unit)"}
   "Cost of Goods Sold" {:debit "Consumes (physical-unit)"}
   "Expense" {:debit "Consumes/Provides value"}
   "Wage Expense" {:debit "Receives labor"}
   "Wages Payable" {:credit "Requires payment"}
   "Notes Payable" {:credit "Requires (provides monetary-unit)"}})

(defn- get-account-hint
  "Get the assertion hint for an account and effect (:debit or :credit)."
  [account effect]
  (get-in account-assertion-hints [account effect]))

(defn je-constructor [problem & {:keys [disabled?] :or {disabled? false}}]
  (let [accounts (:available-accounts problem)
        all-accounts (vec (concat (:asset accounts [])
                                 (:liability accounts [])
                                 (:revenue accounts [])
                                 (:expense accounts [])))
        debit-acct (:je-debit-account @state/app-state)
        credit-acct (:je-credit-account @state/app-state)
        amount (:je-amount @state/app-state)]
    [:div.je-constructor
     [:h3 (if disabled? "Your Journal Entry:" "Create the Journal Entry:")]
     [:div.je-row
      [:label "Debit:"]
      [:select.account-select
       {:value (or debit-acct "")
        :disabled disabled?
        :on-change #(state/set-je-debit-account! (.. % -target -value))}
       [:option {:value ""} "-- Select Debit Account --"]
       (for [account all-accounts]
         (let [hint (get-account-hint account :debit)]
           ^{:key (str "debit-" account)}
           [:option {:value account
                     :title (when hint (str "← " hint))}
            (if hint
              (str account " ← " hint)
              account)]))]
      [:input.amount-input
       {:type "number"
        :placeholder "Amount"
        :value (or amount "")
        :disabled disabled?
        :on-change #(state/set-je-amount! (.. % -target -value))}]]

     [:div.je-row
      [:label "Credit:"]
      [:select.account-select
       {:value (or credit-acct "")
        :disabled disabled?
        :on-change #(state/set-je-credit-account! (.. % -target -value))}
       [:option {:value ""} "-- Select Credit Account --"]
       (for [account all-accounts]
         (let [hint (get-account-hint account :credit)]
           ^{:key (str "credit-" account)}
           [:option {:value account
                     :title (when hint (str "← " hint))}
            (if hint
              (str account " ← " hint)
              account)]))]]]))

(declare chain-panel)
;; The cost-matching panel is shared by the Guided Year and the
;; simulation, and defined after both mount points.
(declare costing-owed-panel)

(defn- narrative-paragraphs
  "A narrative as paragraphs. Templates carry blank lines where the story
   turns -- the standing backstory, then what happened today -- and HTML
   collapses those to a single space unless they are made into real
   elements. The break is the point, so make it one."
  [text]
  (into [:<>]
        (for [[i para] (map-indexed vector (str/split (or text "") #"\n\n+"))
              :when (not (str/blank? para))]
          ^{:key i} [:p (str/trim para)])))

(defn narrative-panel []
  (let [problem (state/current-problem)
        is-reverse? (= (:problem-type problem) "reverse")
        is-construct? (= (:problem-type problem) "construct")]
    [:div.column.narrative-panel
     [:h2 (cond
            is-reverse? "Journal Entry"
            is-construct? "Transaction"
            :else "Transaction")]
     ;; Levels and problem modes are practice-mode controls; the Guided
     ;; Year's drill is one level at a time, forward only.
     (when-not (or (state/guided-mode?) (state/lessons-mode?)) [level-selector])
     (if problem
       (cond
         is-reverse?
         ;; Reverse problem: Show journal entry + minimal context
         [:div.reverse-problem
          (when-let [context (:context problem)]
            [:div.context
             (when (:counterparty context)
               [:p [:strong "Counterparty: "] (:counterparty context)])
             (when (:date context)
               [:p [:strong "Date: "] (:date context)])])
          [:div.journal-entry
           [:h3 "Journal Entry:"]
           (for [entry (:journal-entry problem)]
             ^{:key (str (:debit entry) "-" (:credit entry))}
             [:div.entry
              [:div.debit [:strong "DR: "] (:debit entry) " " [je-amount (:amount entry)]]
              [:div.credit [:strong "CR: "] (:credit entry) " " [je-amount (:amount entry)]]])]]

         is-construct?
         ;; Construct problem: Show narrative only (JE constructor moved to feedback panel)
         [:div.construct-problem
          [:div.narrative
           (narrative-paragraphs (:narrative problem))]]

         :else
         ;; Forward problem: the narrative, and beside it the company's
         ;; books, because the entry will be read against them. Its own
         ;; card, folded shut, so the transaction is what is being read.
         [:<>
          [:div.narrative
           (when-let [blurb (:company-blurb problem)]
             [:p.company-blurb blurb])
           (narrative-paragraphs (:narrative problem))]
          (when-let [ev (seq (:prior-events problem))]
            [chain-panel ev (str (or (:company problem) "This company") "'s books so far")
             {:collapsed? true}])])
       [:p.loading "Loading problem..."])]))

(defn parameter-input [assertion-code param-key param-spec current-value]
  (let [param-type (:type param-spec)]
    (cond
      (or (= param-type "dropdown") (= param-type :dropdown))
      [:select.parameter-input
       {:value (or current-value "")
        :on-change #(state/update-assertion-parameter!
                     assertion-code
                     param-key
                     (.. % -target -value))}
       [:option {:value ""} (str "-- Select " (:label param-spec) " --")]
       (for [option (:options param-spec)]
         ^{:key (:value option)}
         [:option {:value (:value option)} (:label option)])]

      (or (= param-type "number") (= param-type :number))
      [:input.parameter-input
       {:type "number"
        :placeholder (:label param-spec)
        :value (or current-value "")
        :on-change #(state/update-assertion-parameter!
                     assertion-code
                     param-key
                     (.. % -target -value))}]

      (or (= param-type "text") (= param-type :text))
      [:input.parameter-input
       {:type "text"
        :placeholder (:label param-spec)
        :value (or current-value "")
        :on-change #(state/update-assertion-parameter!
                     assertion-code
                     param-key
                     (.. % -target -value))}]

      (or (= param-type "currency") (= param-type :currency))
      [:input.parameter-input
       {:type "number"
        :step "0.01"
        :placeholder (str (:label param-spec) " ($)")
        :value (or current-value "")
        :on-change #(state/update-assertion-parameter!
                     assertion-code
                     param-key
                     (js/parseFloat (.. % -target -value)))}]

      (or (= param-type "date") (= param-type :date))
      [:input.parameter-input.date-input
       {:type "date"
        :min "2026-01-01"
        :max "2026-12-31"
        :value (or current-value "")
        :on-change #(state/update-assertion-parameter!
                     assertion-code
                     param-key
                     (.. % -target -value))}]

      :else
      [:div (str "Unknown parameter type: " param-type)])))

;; ==================== Recurring patterns ====================
;; An assertive record can repeat itself intelligently. A shop that has
;; bought blank shirts to sell on will, more often than not, buy the next
;; crate to sell on too -- so when the student says what this purchase is
;; FOR, the sentence opens as the record said it last time. The student
;; still has to add the assertion: that the purchase has a purpose is
;; theirs to say. What the purpose is arrives as a default, marked as one,
;; for them to keep or change for this particular transaction.
;;
;; Only where the record holds the pattern. With no earlier purchase of
;; the item there is nothing to repeat, and the purpose stays unanswered,
;; as it always has: choosing between using and selling is the question.

(def ^:private recurring-codes
  "Assertions about what an acquisition is for -- the part of a purchase
   that recurs. Dates, amounts and due dates belong to each event."
  #{:expects :allows})

(def ^:private event-specific-params
  #{:quantity :due-date :date :from-event :has-identifier})

(defn- history-events
  "The record this transaction is being written into: the walkthrough's
   earlier episodes, a practice company's own record, or SP's ledger."
  []
  (let [problem (state/current-problem)]
    (cond
      (state/walkthrough-active?)       (state/walkthrough-events)
      (seq (:prior-events problem))     (:prior-events problem)
      :else                             (keep :assertions (state/ledger)))))

(defn- recurring-pattern
  "The last event in the record that received the same item and said
   CODE about it: what it said, less what belonged to that event alone,
   and which event it was."
  [code selected]
  (let [item-of #(some-> (get-in % [:receives :physical-item]) name)
        item    (item-of selected)]
    (when item
      (when-let [e (last (filter #(and (= item (item-of %)) (map? (get % code)))
                                 (history-events)))]
        ;; A stock in the record says its own item, count and unit; what
        ;; recurs is only what having the goods allows.
        {:params (apply dissoc (get e code)
                        (into event-specific-params [:is-restricted-by :unit :physical-item :receives]))
         :item   item
         :id     (some-> (:has-identifier e) name)
         :date   (get-in e [:has-date :date])}))))

(defn- repeat-pattern!
  "Fill a newly added assertion from the record's last matching purchase.
   Returns truthy when it did, so nothing guesses over the top of it."
  [code]
  (when (contains? recurring-codes code)
    (when-let [{:keys [params] :as source} (recurring-pattern code (state/selected-assertions))]
      (doseq [[k v] params]
        (state/update-assertion-parameter! code k v))
      (state/set-pattern-source! code source)
      (api/note! :pattern-repeated (:id (state/current-problem))
                 {:code (name code) :from (:id source) :item (:item source)})
      true)))

(defn- pattern-note
  "Says where a repeated assertion's values came from, and whether the
   student has since changed them for this transaction."
  [code params]
  (when-let [{:keys [id date item] :as source} (state/pattern-source code)]
    (let [kept? (= (:params source) (select-keys params (keys (:params source))))
          what  (str/replace (str item) "-" " ")
          where (str/join ", " (remove nil? [id date]))]
      [:div.obligation-gloss.pattern-note
       (if kept?
         (str "Repeated from the last purchase of " what
              (when (seq where) (str " (" where ")"))
              ". Change it if this one is different.")
         (str "Changed from the last purchase of " what
              (when (seq where) (str " (" where ")"))
              " for this transaction."))])))

(defn- auto-populate-assertion!
  "Auto-populate assertion parameters at L1+ when assertion is selected."
  [assertion-code]
  (let [code (keyword assertion-code)
        level (state/current-level)
        ;; During the walkthrough the episode tells the story, and the
        ;; problem sitting underneath is a different transaction with
        ;; different numbers. Filling its values in would quietly
        ;; contradict what the student was just asked to record.
        problem (when-not (state/walkthrough-active?) (state/current-problem))
        vars (:variables problem)]
    (when (and (not (repeat-pattern! code)) (>= level 1))
      (case code
        ;; Auto-populate Has Date from problem variables
        :has-date
        (when-let [date (:date vars)]
          (state/update-assertion-parameter! :has-date :date date))

        ;; Not the counterparty. It was filled in from the first of
        ;; :vendor/:customer/:employee that happened to be set -- so on a
        ;; problem naming two parties it answered with whichever the
        ;; template listed first, whether or not that was the party to
        ;; this transaction. It arrived in the December 2025 simulation
        ;; commit with no reason recorded beside it.
        ;;
        ;; And it defeats the dropdown, which is there so that naming the
        ;; party costs no typing while still costing a reading: the
        ;; options are every party the student can see, and picking the
        ;; right one is the question. Answering it for them leaves nothing
        ;; to pick. The date is different -- a problem has one, and the
        ;; student is not being assessed on transcribing it.

        ;; An obligation or expectation names a future flow. The
        ;; classification asks which verb and which unit that flow has,
        ;; and until now nothing on the sentence builder set either -- so
        ;; every level-1 problem was marked wrong however it was answered.
        ;; Whoever owes, provides; SP expects to receive. The unit is the
        ;; other side of the present exchange: money is owed for goods
        ;; taken, goods are owed for money taken.
        ;; Provides and receives are the business's own actions, in an
        ;; obligation as in an exchange: it will provide what it owes and
        ;; receive what it is owed. A sale on credit is therefore
        ;; "requires: receives money"; a purchase on credit "requires:
        ;; provides money".
        :requires
        ;; Direction: if the business has provided and not received (a sale
        ;; on credit, a prepayment to a vendor) it is still to RECEIVE;
        ;; if it has received and not provided (a purchase on credit, a
        ;; customer's advance) it is still to PROVIDE. Cohort c9: keyed on
        ;; physical goods out, a prepaid read "the business must provide".
        (let [sel (state/selected-assertions)
              owed-to-us? (and (contains? sel :provides) (not (contains? sel :receives)))
              ;; What is owed is the other side of the exchange: money
              ;; for goods taken, goods for money taken. Money paid ahead
              ;; is the exception -- what a prepaid buys is usually a
              ;; service, which is the guess `expects` already makes.
              unit (cond
                     (and owed-to-us? (= "monetary-unit" (get-in sel [:provides :unit]))) "service-unit"
                     (= "monetary-unit" (get-in sel (if owed-to-us? [:provides :unit] [:receives :unit]))) "physical-unit"
                     :else "monetary-unit")]
          (state/update-assertion-parameter! :requires :action (if owed-to-us? "receives" "provides"))
          (when-not (get-in sel [:requires :unit])
            (state/update-assertion-parameter! :requires :unit unit))
          ;; The due date the problem computed, when it has one: counting
          ;; thirty or ninety days forward by hand teaches nothing about
          ;; promises, and no classification grades the figure. The record
          ;; does read it -- it is where the term of a prepaid comes from --
          ;; so it should be right. Without one, the day of the transaction,
          ;; so the picker at least opens in the right month.
          (when-not (get-in sel [:requires :due-date])
            (when-let [d (or (:due-date vars) (:date vars))]
              (state/update-assertion-parameter! :requires :due-date d))))

        :expects
        ;; Money out and an expectation: a prepaid, and what is prepaid is
        ;; usually a service. Goods out and an expectation: a sale on
        ;; credit, and what is expected is money.
        ;;
        ;; Goods IN and an expectation: what they are for -- and that one
        ;; is guessed at nothing, because choosing between using them and
        ;; selling them on is the question being asked.
        ;; ...and goods MADE, the same question about what was printed
        ;; (Matt, 2026-10-08).
        (when-not (let [sel (state/selected-assertions)]
                    (or (= "physical-unit" (get-in sel [:receives :unit]))
                        (and (contains? sel :creates) (not (contains? sel :receives)))))
        (let [sel (state/selected-assertions)
              ;; On the business's own promise the expected event is the
              ;; business providing what it owes.
              owes? (= "provides" (get-in sel [:requires :action]))
              unit (cond owes? (get-in sel [:requires :unit] "monetary-unit")
                         (= "monetary-unit" (get-in sel [:provides :unit])) "service-unit"
                         :else "monetary-unit")]
          (state/update-assertion-parameter! :expects :action (if owes? "provides" "receives"))
          (when-not (get-in sel [:expects :unit])
            (state/update-assertion-parameter! :expects :unit unit))))

        ;; What is kept is a promise -- a `requires` -- always; which one
        ;; is the question, and is left for the student.
        :fulfills
        (state/update-assertion-parameter! :fulfills :action "requires")

        ;; No auto-population for other assertions
        nil))))

(defn assertion-button [assertion]
  (let [assertion-code (keyword (:code assertion))
        selected-assertions (state/selected-assertions)
        selected? (contains? selected-assertions assertion-code)
        current-params (get selected-assertions assertion-code)]
    [:div.assertion-item
     [:button.assertion-button
      {:class (str (when selected? "selected")
                   (when (contains? (state/je-highlight) assertion-code)
                     " je-highlight"))
       :on-click #(do
                    (state/toggle-assertion! assertion-code)
                    ;; After toggling ON, auto-populate if applicable
                    (when-not selected?  ; was not selected, now is
                      (auto-populate-assertion! assertion-code))
                    )
       :title (:description assertion)}  ;; Show description on hover
      [:div.assertion-label (:label assertion)]]

     ;; Show parameter inputs if assertion is selected and parameterized
     (when (and selected? (:parameterized assertion))
       [:div.parameters
        (for [[param-key param-spec] (:parameters assertion)]
          ;; Only show physical-item when unit is "physical-unit" (Physical Units)
          (when (or (not= param-key :physical-item)
                    (= (get current-params :unit) "physical-unit"))
            ^{:key param-key}
            [:div.parameter
             [:label (str (:label param-spec)
                         (when (:optional param-spec) " (optional)")
                         ":")]
             [parameter-input assertion-code param-key param-spec
              (get current-params param-key)]]))])]))

(defn assertion-group [domain-key assertions]
  [:div.assertion-group
   [:h4 (name domain-key)]
   (for [assertion assertions]
     ^{:key (:code assertion)}
     [assertion-button assertion])])

(defn assertion-panel []
  (let [assertions (state/available-assertions)]
    [:div.column.assertion-panel
     [:h2 "Select Assertions"]
     [:div.assertion-groups
      (for [[domain-key domain-assertions] assertions]
        ^{:key domain-key}
        [assertion-group domain-key domain-assertions])]]))

;; ==================== Sentence Builder Components ====================
;; New UI for building assertions as natural language sentences

(defn- format-unit-display
  "Format a unit selection for display in the sentence."
  [{:keys [unit physical-item quantity]}]
  (case unit
    "monetary-unit" (str "$" (or quantity "___") " Cash")
    "physical-unit" (str (or quantity "___") " "
                         (or (some-> physical-item (str/replace "-" " ") str/capitalize)
                             "[select item]"))
    "time-unit" (str (or quantity "___") " hours")
    "effort-unit" (str (or quantity "___") " labor effort")
    (str (or quantity "___") " " (or unit "[select unit]"))))

(defn- format-date-display
  "Format a date for display in the sentence."
  [date-str]
  (if (and date-str (re-matches #"\d{4}-\d{2}-\d{2}" date-str))
    (let [[year month day] (str/split date-str #"-")
          months ["January" "February" "March" "April" "May" "June"
                  "July" "August" "September" "October" "November" "December"]
          month-idx (dec (js/parseInt month))
          day-num (js/parseInt day)]
      (str (nth months month-idx) " " day-num ", " year))
    (or date-str "[select date]")))

(defn- inline-date-input
  "Inline date input for sentence builder.

   `earliest`, where given, is the day the transaction happened: nothing
   it promises can fall due before it, and an empty picker opens there
   instead of on today's date, which has nothing to do with the problem."
  ([assertion-code param-key current-value] (inline-date-input assertion-code param-key current-value nil))
  ([assertion-code param-key current-value earliest]
  [:input.sentence-input.date-input
   {:type "date"
    :min (or earliest "2026-01-01")
    :max "2028-12-31"
    :value (or current-value "")
    :on-change #(state/update-assertion-parameter!
                 assertion-code param-key
                 (.. % -target -value))}]))

(defn- inline-number-input
  "Inline number input for sentence builder."
  [assertion-code param-key current-value placeholder]
  [:input.sentence-input.number-input
   {:type "number"
    :placeholder (or placeholder "___")
    :value (or current-value "")
    :style {:width (str (max 8 (+ 2 (count (str current-value)))) "ch")}
    :on-change #(state/update-assertion-parameter!
                 assertion-code param-key
                 (.. % -target -value))}])

(defn- inline-text-input
  "Inline text input for sentence builder."
  [assertion-code param-key current-value placeholder]
  [:input.sentence-input.text-input
   {:type "text"
    :placeholder (or placeholder "___")
    :value (or current-value "")
    :style {:width (str (max 8 (+ 2 (count (str current-value)))) "ch")}
    :on-change #(state/update-assertion-parameter!
                 assertion-code param-key
                 (.. % -target -value))}])

(defn- inline-dropdown
  "Inline dropdown for sentence builder."
  [assertion-code param-key options current-value placeholder]
  [:select.sentence-input.dropdown-input
   {:value (or current-value "")
    :on-change #(state/update-assertion-parameter!
                 assertion-code param-key
                 (.. % -target -value))}
   [:option {:value ""} (or placeholder "select...")]
   (for [option options]
     ^{:key (:value option)}
     [:option {:value (:value option)} (:label option)])])

(defn- confidence-slider
  "Confidence level slider with percentage display.

   It used to read 85% before the student had touched it, while the
   selection held no confidence at all -- so an answer that looked
   complete was graded incomplete, and the reason given (`Confidence
   needs a value`) contradicted the screen. Every credit sale and every
   prepaid was gradeable wrong this way.

   The handle has to sit somewhere, so it sits at the middle and says so.
   A click writes the value even when it does not move the handle, so a
   student who wants the number it is already showing gets it."
  ([assertion-code current-value] (confidence-slider assertion-code current-value nil))
  ([assertion-code current-value unset-label]
  (let [set?  (number? current-value)
        value (if set? current-value 50)
        write #(state/update-assertion-parameter!
                 assertion-code :confidence
                 (js/parseInt (.. % -target -value)))]
    [:span.confidence-input
     [:input.sentence-input.slider-input
      {:type "range"
       :min 0
       :max 100
       :step 5
       :value value
       :class (when-not set? "unset")
       :on-change write
       :on-click write}]
     (if set?
       [:span.confidence-value (str value "%")]
       ;; Short, and the same width as a figure (see .confidence-value):
       ;; a longer label here re-wrapped the sentence on the first click,
       ;; and the slider moved out from under the pointer (Matt,
       ;; 2026-10-07).
       [:span.confidence-value.unset (or unset-label "not set")])])))

(defn- customer-context-display
  "Display customer payment history context for confidence decisions."
  [customer-name customer-profiles]
  (when-let [profile (get customer-profiles customer-name)]
    [:div.customer-context
     [:div.context-header "Customer Payment History:"]
     [:div.context-body
      [:p [:strong customer-name] " has paid on time for "
       [:span.highlight (str (:total-orders profile) " orders")] "."]
      [:p "Historical payment rate: "
       [:span.highlight (str (:history-rate profile) "%")]]
      [:p "Industry average: "
       [:span.highlight (str (:industry-avg profile) "%")]]]]))

(defn- vendor-context-display
  "Display vendor reliability context for prepaid expense confidence decisions."
  [vendor-name vendor-profiles]
  (when-let [profile (get vendor-profiles vendor-name)]
    [:div.customer-context  ;; Reuse same styling
     [:div.context-header "Vendor Reliability:"]
     [:div.context-body
      [:p [:strong vendor-name] " has been in business for "
       [:span.highlight (str (:years-in-business profile) " years")] "."]
      [:p "Historical reliability rate: "
       [:span.highlight (str (:reliability-rate profile) "%")]]
      [:p "Industry average: "
       [:span.highlight (str (:industry-avg profile) "%")]]]]))

(defn- sentence-section
  "A section of the sentence (main, obligation, expectation, etc.)."
  [section-type label children]
  [:div.sentence-section {:class (name section-type)}
   (when label
     [:div.section-label label])
   [:div.section-content children]])

(defn- remove-assertion-button
  "Small button to remove an assertion from the sentence.

   The entry redraws when it goes, without anything here saying so: a
   watch on the selected assertions does it (api.cljs), which is also
   why editing a parameter redraws."
  [assertion-code]
  [:button.remove-assertion
   {:on-click #(state/toggle-assertion! assertion-code)
    :title "Remove this assertion"}
   "×"])

(declare format-currency)

;; ==================== Designs and varieties ====================
;; A design allows printing ITS variety, and each variety is its own good.
;; The problem names the design; the student selects it, as they select a
;; batch (Matt, 2026-10-08; DESIGNS-AND-VARIETIES.org). Nothing is
;; preselected.

(defn- variety-label [v]
  (->> (str/split (str v) #"-") (map str/capitalize) (str/join " ")))

(defn- design-options
  "The designs this problem can mean: the one its narrative names, and
   those the company's record holds."
  []
  (let [p      (state/current-problem)
        events (if (state/walkthrough-active?) (state/walkthrough-events) (:prior-events p))
        named  (some-> (get-in p [:variables :design]) name)
        held   (keep #(some-> (get-in % [:allows :creates-variety]) name) events)]
    (vec (for [v (distinct (remove nil? (cons named held)))]
           {:value v :label (variety-label v)}))))

(defn- client-flow-item
  "The stock a flow draws on: the item, and its variety. Mirrors
   chain/flow-item on the server, whose keys the batches come back under."
  [flow]
  (let [base (some-> (:physical-item flow) name)
        v    (some-> (:variety flow) name not-empty)]
    (when base (if v (str base "/" v) base))))

(defn- variety-select
  "Which design's variety, for printed shirts; \"plain\" is the company's
   own logo, which needs only the printer."
  [value on-change]
  (let [opts (design-options)]
    (when (seq opts)
      [:select.inline-select
       {:value (or value "")
        :on-change #(on-change (not-empty (.. % -target -value)))}
       [:option {:value ""} "plain (company logo)"]
       (for [o opts]
         ^{:key (str "variety-" (:value o))}
         [:option {:value (:value o)} (str (:label o) " design")])])))

(defn- design-select
  "Which design this is, for a design bought or made."
  [value on-change]
  (let [opts (design-options)]
    [:select.inline-select
     {:value (or value "")
      :class (when-not value "unset")
      :on-change #(on-change (not-empty (.. % -target -value)))}
     [:option {:value ""} "which design?"]
     (for [o opts]
       ^{:key (str "design-" (:value o))}
       [:option {:value (:value o)} (:label o)])]))

(defn- render-provides-fragment
  "Render the 'provides' part of the sentence."
  [params]
  (let [item-options [{:value "printed-tshirts" :label "Printed T-Shirts"}
                      {:value "blank-tshirts" :label "Blank T-Shirts"}]]
    [:span.assertion-fragment.provides
     [:span.verb "provides "]
     [inline-number-input :provides :quantity (:quantity params) "qty"]
     " "
     (if (= (:unit params) "physical-unit")
       [:span
        [inline-dropdown :provides :physical-item item-options (:physical-item params) "item"]
        (when (= "printed-tshirts" (:physical-item params))
          [variety-select (:variety params)
           #(state/update-assertion-parameter! :provides :variety %)])
        ;; Which batch? The chain lists what could be sold and what each
        ;; batch cost; naming one prices the sale from it (specific
        ;; identification). Unnamed, the average prices it.
        ;;
        ;; Only in the walkthrough, where episode 5 asks for it here by
        ;; name and narrates what appears. Everywhere else costing is the
        ;; second act: recognizing the revenue is what raises the
        ;; question, and the costing step below the revenue lines is
        ;; where it gets asked. Offering it inline let a student cost the
        ;; sale before recognizing it -- and made the step that follows
        ;; look like something they had already done.
        ;; ...and in the capstone's own year, where there is no verdict
        ;; to open a costing step: naming the batch is part of recording
        ;; the sale.
        (when-let [bs (and (or (state/walkthrough-active?) (state/capstone-active?))
                           (seq (get-in (state/derived-je) [:batches (keyword (or (client-flow-item params) ""))])))]
          [:span
           [:span.connector " from "]
           [inline-dropdown :provides :from-event
            (for [b bs]
              {:value (:id b)
               :label (str (:id b) " — " (:date b) ": " (:left b) " of " (:units b) " left"
                           (when (:unit-cost b) (str " at " (format-currency (:unit-cost b)) " each")))})
            (:from-event params) "which batch?"]])]
       [:span.unit-label "cash"])
     [remove-assertion-button :provides]]))

(defn- render-receives-fragment
  "Render the 'receives' part of the sentence."
  [params]
  (let [item-options [{:value "printed-tshirts" :label "Printed T-Shirts"}
                      {:value "blank-tshirts" :label "Blank T-Shirts"}
                      {:value "ink-cartridges" :label "Ink Cartridges"}
                      {:value "t-shirt-printer" :label "T-Shirt Printer"}]]
    ;; A logo design is not among the physical units: it is received as
    ;; intellectual property, which is what makes it an intangible.
    [:span.assertion-fragment.receives
     [:span.verb "receives "]
     ;; A service is not counted. There is one of it, the record says so,
     ;; and asking how many only invites 1 as noise in the sentence.
     ;; Everything else -- hours, units, shares -- is genuinely countable
     ;; and keeps its box.
     (when-not (= (:unit params) "service-unit")
       [:span [inline-number-input :receives :quantity (:quantity params) "qty"] " "])
     ;; An intangible still has to be named -- the record needs to know
     ;; WHICH right was acquired to say anything about it later -- so it
     ;; gets an item too. What it does not get is a physical denomination.
     (cond
       (= (:unit params) "physical-unit")
       [:span
        [inline-dropdown :receives :physical-item item-options (:physical-item params) "item"]]

       (= (:unit params) "intellectual-property")
       [:span
        [inline-dropdown :receives :physical-item
         [{:value "logo-design" :label "Logo Design"}]
         (:physical-item params) "which right?"]
        (when (= "logo-design" (:physical-item params))
          [:span [:span.connector " called "]
           [design-select (:variety params)
            #(state/update-assertion-parameter! :receives :variety %)]])
        [:span.unit-label " (no physical substance)"]]

       :else
       [:span.unit-label (case (:unit params)
                           "service-unit" "a service"
                           "effort-unit" "hours of labor"
                           "time-unit" "time"
                           "ownership-units" "ownership units"
                           "cash")])
     [remove-assertion-button :receives]]))

(defn- counterparty-options
  "The parties this problem could plausibly name.

   Gathered from what the student can already see: the transaction's own
   variables, the record of the company it belongs to, and their own
   ledger. Several names, so the narrative still has to be read -- the
   question \"which party?\" survives; only the typing goes.

   A dropdown rather than a free-text field because the name is data
   entry, not the thing being assessed. A misspelt vendor was failing a
   classification for a reason that has nothing to do with accounting."
  [current]
  (let [problem    (state/current-problem)
        vars       (:variables problem)
        from-vars  (map #(get vars %)
                        ;; Every name a template gives the other party
                        ;; (grep :has-counterparty {:name in the templates).
                        [:customer :vendor :employee :owner :counterparty :party :supplier
                         :designer :lender :borrower :investor :tax-collector :issuer])
        events     (concat (:prior-events problem)
                           (state/walkthrough-events)
                           (map :assertions (state/ledger)))
        from-chain (map #(get-in % [:has-counterparty :name]) events)
        ;; A template may name the other party outright -- a dividend is
        ;; paid to \"Stockholders\" -- with no variable behind it. The
        ;; name is not what is assessed, so offering it costs nothing
        ;; and leaving it out made the problem unanswerable.
        from-key   [(get-in problem [:correct-assertions :has-counterparty :name])]]
    (->> (concat from-vars from-chain from-key [current])
         (filter string?)
         (remove str/blank?)
         distinct
         sort
         (mapv (fn [n] {:value n :label n})))))

(defn- render-counterparty-fragment
  "Render the counterparty part of the sentence."
  [params connector]
  (let [opts (counterparty-options (:name params))]
    [:span.assertion-fragment.counterparty
     [:span.connector (str " " connector " ")]
     ;; Where the record offers no names at all, typing is still the
     ;; only way to say who.
     (if (seq opts)
       [inline-dropdown :has-counterparty :name opts (:name params) "which party?"]
       [inline-text-input :has-counterparty :name (:name params) "party name"])
     [remove-assertion-button :has-counterparty]]))

(defn- render-requires-section
  "Render the 'requires' obligation section.
   Context-aware: determines who is obligated based on main event structure.
   - Credit sale (SP provides goods) → counterparty must provide cash
   - Credit purchase (SP receives goods) → SP must provide cash to counterparty"
  [params counterparty-name is-purchase?]
  ;; Said from the business's side, always: it must provide what it owes,
  ;; and it is to receive what it is owed. The closing gloss names whose
  ;; promise this is, which the verb alone left ambiguous.
  (let [owes?  (not= "receives" (:action params))
        ;; Whose promise, or to whom. An exchange names the other party on
        ;; the sentence and the promise is theirs or to them. An accrual
        ;; has no exchange -- wages earned, interest run up -- and the
        ;; promise is the only place the party can be said. Said as a
        ;; role, which is what names the payable: employees are owed
        ;; wages, a lender is owed interest.
        party  (or counterparty-name
                   (get {"employees" "employees" "lender" "the lender" "borrower" "the borrower"
                         "supplier" "a supplier" "customer" "a customer" "owner" "the owner"}
                        (:party params))
                   "the counterparty")
        party-select (when-not counterparty-name
                       [inline-dropdown :requires :party
                        [{:value "employees" :label "employees"}
                         {:value "lender" :label "the lender"}
                         {:value "borrower" :label "the borrower"}
                         {:value "supplier" :label "a supplier"}
                         {:value "customer" :label "a customer"}
                         {:value "owner" :label "the owner"}]
                        (:party params) "whom?"])
        ;; Nothing falls due before the event that promised it, and the
        ;; calendar should open in the month of the transaction rather
        ;; than in whatever month the student happens to be sitting in.
        earliest (get-in (state/current-problem) [:variables :date])]
    [sentence-section :obligation "This creates an obligation:"
     [:<>
     [:div.requires-content
      [:span.party-name "The business"]
      [:span (if owes? " must provide " " is to receive ")]
      ;; A service is not counted, here as on `receives`. Asked how many
      ;; services a year of maintenance is, a student reasonably answers
      ;; 12 -- which is the number of MONTHS, and the box was never
      ;; asking about months.
      (when-not (= (:unit params) "service-unit")
        [:span [inline-number-input :requires :quantity (:quantity params) "amount"] " "])
      [inline-dropdown :requires :unit [{:value "monetary-unit" :label "cash"}
                                       {:value "physical-unit" :label "goods"}
                                       {:value "service-unit" :label "services"}]
       (:unit params) "what"]
      [:span (if owes? " to " " from ")]
      (or party-select [:span party])
      [:span " by "]
      [inline-date-input :requires :due-date (:due-date params) earliest]
      [:span.obligation-gloss (if owes?
                                " — a debt the business owes."
                                (str " — a claim the business holds; " party " must provide it."))]
      [remove-assertion-button :requires]]
     ;; Scaffold for the one omission the entry cannot show. On a claim
     ;; owed TO the business `expects` posts nothing, so a sentence
     ;; without it looks finished and balanced, and the first the student
     ;; hears of it is a miss and a new problem. A question, not an added
     ;; assertion: that bound-to is not will is the thing to notice, and
     ;; naming `expects` would do the noticing for them. Not on the
     ;; business's own debt, where `expects` is optional. Gone once the
     ;; student has got such a claim right (progress :demonstrated).
     (when (and (not owes?)
                (not (contains? (state/selected-assertions) :expects))
                (not (some #{"claim-expects" :claim-expects}
                           (:demonstrated (state/progress)))))
       [:div.obligation-gloss.claim-prompt
        (if (= "monetary-unit" (:unit params))
          "Bound to pay is not the same as will pay. Has the business said how sure it is?"
          "Bound to deliver is not the same as will deliver. Has the business said how sure it is?")])]]))

(defn- assertion-param-options
  "The dropdown options the server resolved for this assertion parameter.
   The item list lives in one place -- physical-items on the backend -- and
   arrives already resolved, so nothing here needs its own copy of it."
  [assertion-code param-key]
  (->> (state/available-assertions)
       (mapcat val)
       (filter #(= (keyword (:code %)) (keyword assertion-code)))
       first
       :parameters
       param-key
       :options))

(defn- item-select
  "A dropdown for an assertion that names a thing without providing or
   receiving it."
  [assertion-code param-key value]
  [:select.inline-select
   {:value (or value "")
    :on-change #(state/update-assertion-parameter! assertion-code param-key
                                                   (.. % -target -value))}
   [:option {:value ""} "item"]
   (for [opt (assertion-param-options assertion-code param-key)]
     ^{:key (str (name assertion-code) "-" (name param-key) "-" (:value opt))}
     [:option {:value (:value opt)} (:label opt)])])

(defn- render-transformation-section
  "What a transformation used up, or what it made.

   A transformation may consume more than one thing -- printing a shirt
   takes a blank shirt AND ink -- so this renders a row per flow with a
   way to add another. Creating is written the same way for symmetry,
   though SP only ever makes one thing at a time so far."
  [code label]
  (let [rows (state/flows code)
        rows (if (seq rows) rows [{}])]
    [sentence-section :transformation label
     [:div.transformation-content
      (doall
        (for [[idx flow] (map-indexed vector rows)]
          ^{:key (str (name code) "-" idx)}
          [:div.transformation-row
           [:input.inline-number
            {:type "number" :placeholder "qty" :value (or (:quantity flow) "")
             :on-change #(state/update-flow-parameter! code idx :quantity
                                                       (.. % -target -value))}]
           [:select.inline-select
            {:value (or (:physical-item flow) "")
             ;; The denomination follows the item: a design made in-house
             ;; is a right with no physical substance, and saying so is
             ;; what keeps it off the inventory lines.
             :on-change #(let [item (.. % -target -value)]
                           (state/update-flow-parameter! code idx :unit
                                                         (if (= item "logo-design") "intellectual-property" "physical-unit"))
                           (state/update-flow-parameter! code idx :physical-item item))}
            [:option {:value ""} "item"]
            (for [opt (assertion-param-options :receives :physical-item)]
              ^{:key (str (name code) "-" idx "-" (:value opt))}
              [:option {:value (:value opt)} (:label opt)])]
           (case (:physical-item flow)
             "printed-tshirts" [variety-select (:variety flow)
                                #(state/update-flow-parameter! code idx :variety %)]
             "logo-design"     [:span [:span.connector " called "]
                                [design-select (:variety flow)
                                 #(state/update-flow-parameter! code idx :variety %)]]
             nil)
           ;; Which batch was used up? As on a sale: name it and the
           ;; input costs what that batch cost.
           (when-let [bs (and (= code :consumes)
                              (seq (get-in (state/derived-je) [:batches (keyword (or (client-flow-item flow) ""))])))]
             [:select.inline-select
              {:value (or (:from-event flow) "")
               :on-change #(state/update-flow-parameter! code idx :from-event (.. % -target -value))}
              [:option {:value ""} "from which batch?"]
              (for [b bs]
                ^{:key (str (name code) "-" idx "-b-" (:id b))}
                [:option {:value (:id b)}
                 (str (:id b) " — " (:date b) ": " (:left b) " left"
                      (when (:unit-cost b) (str " at " (format-currency (:unit-cost b)) " each")))])])
           (when (> (count rows) 1)
             [:button.remove-flow
              {:title "Remove this one"
               :on-click #(state/remove-flow! code idx)} "×"])]))
      [:button.add-flow
       {:on-click #(state/add-flow! code)}
       (str "+ another " (if (= code :consumes) "input" "output"))]
      [remove-assertion-button code]]]))

(defn- render-capability
  "A capacity to produce: what the thing turns into what, itself still
   there afterward. A capability may take several inputs -- printing a
   shirt takes a blank shirt AND ink, and the research example's `allows`
   consumes a list. One select per input, plus a way to add another."
  [params]
  (let [inputs (let [v (:consumes-items params)]
                 (cond (seq v) (vec v)
                       (:consumes-item params) [(:consumes-item params)]
                       :else [""]))
        set-inputs! #(state/update-assertion-parameter! :allows :consumes-items %)
        own (into #{} (keep #(some-> (:physical-item %) name))
                  (concat (state/flows :receives) (state/flows :creates)))]
    [:span
     [:span " — turning "]
     (doall
       (for [[i item] (map-indexed vector inputs)]
         ^{:key (str "allows-in-" i)}
         [:span
          (when (pos? i) [:span " and "])
          [:select.inline-select
           {:value (or item "")
            :on-change #(set-inputs! (assoc inputs i (.. % -target -value)))}
           [:option {:value ""} "item"]
           (for [opt (assertion-param-options :allows :consumes-items)
                 ;; What this event brought in cannot be consumed by
                 ;; what it allows and still be there: that is a stock,
                 ;; and "consume them making something" says it.
                 :when (not (contains? own (:value opt)))]
             ^{:key (str "allows-in-" i "-" (:value opt))}
             [:option {:value (:value opt)} (:label opt)])]
          (when (> (count inputs) 1)
            [:button.remove-flow
             {:title "Remove this one"
              :on-click #(set-inputs! (vec (keep-indexed (fn [j x] (when (not= i j) x)) inputs)))} "×"])]))
     [:button.add-flow
      {:on-click #(set-inputs! (conj inputs ""))}
      "+ another input"]
     [:span " into "]
     [item-select :allows :creates-item (:creates-item params)]
     ;; A design allows printing ITS variety. Asked only where this
     ;; event acquires or makes a design.
     (when (and (= "printed-tshirts" (:creates-item params))
                (some #(= "logo-design" (:physical-item %))
                      (concat (state/flows :receives) (state/flows :creates))))
       [:span [:span.connector " of the "]
        [design-select (:creates-variety params)
         #(state/update-assertion-parameter! :allows :creates-variety %)]
        [:span " design"]])]))

(defn- render-allows-section
  "What having this thing makes possible.

   Everything a business acquires to hold is a capacity, and which kind
   decides its account (Matt, 2026-12-03). Goods that allow their own
   sale are merchandise; goods that allow their own use are raw
   materials; a thing that allows turning other things into something,
   and is still there afterward, is equipment. One assertion, and the
   student says which. Nothing about the thing received answers for
   them: a printer in a shop that resells printers is merchandise.

   The stock forms carry :action (\"provides\", \"consumes\"); the
   capacity to produce carries what it turns into what and no :action,
   as it always has."
  [params]
  ;; No default: which of the three this is IS the question.
  (let [action (some-> (:action params) name)
        mode   (cond action action
                     (or (some? (:consumes-items params)) (:consumes-item params)) "transforms"
                     :else "")
        ;; "it" for a printer, "them" for a crate of shirts
        many?  (some (fn [f] (let [q (js/parseFloat (:quantity f))] (and (not (js/isNaN q)) (> q 1))))
                     (concat (state/flows :receives) (state/flows :creates)))
        put!   (fn [k v] (state/update-assertion-parameter! :allows k v))
        choose! (fn [v]
                  (case v
                    "provides"   (do (put! :action "provides") (put! :consumes-items nil)
                                     (put! :creates-item nil) (put! :creates-variety nil))
                    "consumes"   (do (put! :action "consumes") (put! :consumes-items nil)
                                     (put! :creates-variety nil))
                    "transforms" (do (put! :action nil) (put! :creates-item nil)
                                     (put! :consumes-items [""]))
                    (do (put! :action nil) (put! :consumes-items nil) (put! :creates-item nil))))]
    [sentence-section :capability "This makes possible:"
     [:div.allows-content
      [:div.purpose-intent
       [:span (if many? "Having these allows the business to " "Having this allows the business to ")]
       [:select.inline-select
        {:value mode
         :class (when (= "" mode) "unset")
         :on-change #(choose! (.. % -target -value))}
        [:option {:value ""} "do what?"]
        [:option {:value "provides"} (if many? "provide them to customers as they are" "provide it to a customer as it is")]
        [:option {:value "consumes"} (if many? "consume them making something" "consume it making something")]
        [:option {:value "transforms"} (if many? "make things with them, and still have them" "make things with it, and still have it")]]
       (when (= "consumes" mode)
         [:span
          [:span " — making "]
          [inline-dropdown :allows :creates-item
           [{:value "printed-tshirts" :label "Printed T-Shirts"}
            {:value "blank-tshirts" :label "Blank T-Shirts"}]
           (:creates-item params) "what?"]])
       (when (= "transforms" mode)
         [render-capability params])
       [remove-assertion-button :allows]]
      (when-not (= "" mode)
        [:div.obligation-gloss.purpose-gloss
         (case mode
           "provides"   "Held to be provided to customers for money: merchandise."
           "consumes"   "Held to be consumed making something else: raw materials."
           ;; The same capacity on a thing with no physical substance
           ;; is an intangible, and the record says which on receives.
           "transforms" (if (= "intellectual-property"
                               (some-> (:receives (state/selected-assertions)) :unit name))
                          "Held to produce with, and not consumed by it: an intangible asset, because what was received has no physical substance."
                          "Held to produce with, and not consumed by it: equipment.")
           nil)])
      [pattern-note :allows params]]]))

(defn- chain-capabilities
  "The events in the chain that granted a capability -- said `allows` --
   as options: what an `is-allowed-by` can point at. The research example
   points at the event, not the machine."
  []
  (let [events (if (state/walkthrough-active?)
                 (state/walkthrough-events)
                 (:prior-events (state/current-problem)))]
    (for [ev events
          ;; a capacity to make things, not a stock: goods that allow
          ;; their own sale or use carry an :action and are no press
          :when (and (:allows ev) (:has-identifier ev) (not (get-in ev [:allows :action])))
          :let [al (:allows ev)
                ins (or (seq (:consumes-items al)) (some-> (:consumes-item al) vector))]]
      ;; Short: a select is as wide as its longest option, and the
      ;; recipe spelled out in full pushed the pane past its column.
      ;; What it allows is said by the note under the pane.
      {:value (:has-identifier ev)
       :label (let [recd (:receives ev)
                    what (cond (:variety recd) (str (variety-label (:variety recd)) " design")
                               (:physical-item recd) (str/replace (:physical-item recd) "-" " ")
                               :else "capability")]
                (str (:has-identifier ev) " — " what ", " (get-in ev [:has-date :date])))})))

(defn- framework-select
  "A dropdown over the legal frameworks the server offers for this
   assertion. The list lives on the backend beside the classifications
   that grade against it, so nothing here keeps a copy."
  [assertion-code value placeholder]
  [:select.inline-select
   {:value (or value "")
    :on-change #(state/update-assertion-parameter! assertion-code :framework (.. % -target -value))}
   [:option {:value ""} placeholder]
   (for [o (assertion-param-options assertion-code :framework)]
     ^{:key (str (name assertion-code) "-" (:value o))}
     [:option {:value (:value o)} (:label o)])])

(defn- render-is-allowed-by-section
  "What made this event possible: the event that granted the capability,
   or the law that made the exchange one the business could make at all.

   Both, when the record says both -- a press makes printing possible and
   the UCC makes selling the result enforceable, and an event may rest on
   the two of them at once."
  [params]
  (let [caps (seq (chain-capabilities))]
    [sentence-section :capability "This is:"
     [:div
     [:div.allowed-by-content
      [:span "allowed by "]
      (if caps
        ;; More than one thing can make an event possible: printing a
        ;; design's variety rests on the printer AND the design.
        (let [cur  (let [c (:capacity params)]
                     (cond (sequential? c) (vec c) (some? c) [c] :else [""]))
              put! (fn [v] (let [v (vec (remove str/blank? v))]
                             (state/update-assertion-parameter! :is-allowed-by :capacity
                                                                (case (count v) 0 nil 1 (first v) v))))]
          [:span
           (doall
             (for [[i c] (map-indexed vector cur)]
               ^{:key (str "cap-row-" i)}
               [:span
                (when (pos? i) [:span " and "])
                [:select.inline-select
                 {:value (or c "")
                  :on-change #(put! (assoc cur i (.. % -target -value)))}
                 [:option {:value ""} "which event?"]
                 (for [o caps]
                   ^{:key (str "cap-" i "-" (:value o))}
                   [:option {:value (:value o)} (:label o)])]
                (when (> (count cur) 1)
                  [:button.remove-flow
                   {:title "Remove this one"
                    :on-click #(put! (vec (keep-indexed (fn [j x] (when (not= i j) x)) cur)))} "×"])]))
           [:button.add-flow
            {:on-click #(state/update-assertion-parameter! :is-allowed-by :capacity (conj cur ""))}
            "+ another"]])
        [item-select :is-allowed-by :capacity (:capacity params)])
      ;; A law that allows an event never changes a 2101 entry; in 2101,
      ;; what made an event possible is a capacity the business bought.
      ;; Offered again in Intermediate (Matt, 2026-10-08).
      (when (and (seq (assertion-param-options :is-allowed-by :framework))
                 (>= (or (state/current-level) 0) 99))
        [:span
         [:span " under "]
         [framework-select :is-allowed-by (:framework params) "which law?"]])
      [remove-assertion-button :is-allowed-by]]
     ;; Filled in by the builder, not the student: say so, and say why.
     (when-let [id (state/capacity-auto)]
       (when (= id (:capacity params))
         [:div.obligation-gloss.capacity-auto
          (str "Filled in for you. What this uses and makes matches what "
               (str/join " and " (if (sequential? id) id [id]))
               " allows, so that is what made it possible. "
               "Capacity bought earlier is what lets the business do this now.")]))]]))

;; Kept promises. Which one this keeps is the student's to say -- the
;; same question the batch picker asks of a sale, pointed at the record's
;; promises instead of its lots -- so nothing is preselected, even when
;; the record holds only one. The choice is the promise itself
;; (CreditSale-R/requires), not the event it was made in: many things can
;; happen in one event (Matt, 2026-10-07).
(def ^:private promise-kind-labels
  {"declared"   "dividend declared"
   "accrued"    "accrued"
   "earned"     "earned, not yet collected"
   "borrowing"  "note signed"
   "payable"    "owed to a supplier"
   "receivable" "owed by a customer"
   "lending"    "note received"
   "advance"    "paid in advance by a customer"
   "prepaid"    "paid ahead to a supplier"})

(defn- render-fulfills-section
  "Which earlier promise this event keeps, chosen from the record's open
   promises. The derivation clears the account that promise sits in."
  [params]
  (if (= "expects" (some-> (:action params) name))
    ;; A forecast, not a promise: stated from the batch the goods came
    ;; out of, not chosen (Matt, 2026-12-04). It goes when the batch does.
    (let [f     (:fulfilment (state/derived-je))
          batch (first (str/split (str (:event params)) #"/"))]
      [sentence-section :expectation "This fulfills an earlier expectation:"
       [:div.fulfills-content
        [:span (str "fulfilling the expectation made in " batch)]
        (when (and (= (:event f) (:event params)) (:each f))
          [:span (str ", to provide them for " (format-currency (:each f)) " each")])
        [:span "."]
        [:div.obligation-gloss.purpose-gloss
         "Stated from the batch you named. It moves nothing; the record uses it to say how far the forecast has been fulfilled."]]])
  (let [open (:open-promises (state/derived-je))]
    [sentence-section :obligation "This fulfills an earlier promise:"
     [:div.fulfills-content
      [:span "fulfilling "]
      (if (seq open)
        [inline-dropdown :fulfills :event
         (for [p open]
           {:value (:id p)
            :label (str "the promise made in " (or (:event p) (:id p))
                        " — " (get promise-kind-labels (name (:kind p)) (name (:kind p)))
                        " " (:date p)
                        (when (:amount p) (str ", " (format-currency (:amount p))))
                        (when (:counterparty p) (str ", " (:counterparty p))))})
         (:event params) "which promise?"]
        [:span.obligation-gloss "— the record holds no open promise to fulfill."])
      [remove-assertion-button :fulfills]]])))

(defn- render-legal-framework-section
  "A law that compelled this event, or protects what it made.

   `requires` and `expects` record what parties promised each other;
   these record what stands behind the promise. A student has been
   pointing at earlier events for two levels to say why an account is
   what it is -- this points at a statute for the same reason."
  [assertion-code params]
  (let [protects? (= :is-protected-by assertion-code)]
    [sentence-section :legal "The law behind this:"
     [:div.legal-content
      [:span (if protects? "protected by " "required by ")]
      [framework-select assertion-code (:framework params)
       (if protects? "which protection?" "which rule?")]
      [:span.obligation-gloss
       (if protects?
         " — the business did not have to ask; the law attaches to what it made."
         " — the business had no choice about this one.")]
      [remove-assertion-button assertion-code]]]))

(defn- forecast-met?
  "Has the student reached the Reporting lesson, where a purchase's
   forecast -- what the goods are expected to sell for -- is first read?"
  []
  (let [order (vec tutorials/lesson-sequence)
        at    #(.indexOf order %)]
    (or (state/capstone-active?)
        (contains? (set (state/unlocked-levels)) 9)
        (and (<= 0 (at (state/current-level)))
             (>= (at (state/current-level)) (at 9))))))

(defn- render-purpose-section
  "What the goods that just came in are FOR.

   The same assertion as an expectation about a customer's payment -- a
   future event, and how sure you are of it -- pointed at your own plan
   instead of somebody else's action. It is what separates raw materials
   from merchandise, and nothing else in the transaction does: the same
   shirts, the same money, the same vendor.

   Note that a probability here is not idle, though a probability on
   your own PROMISE would be. You decide whether you pay a bill you have
   agreed to pay; you do not entirely decide whether these get printed.
   The press may break, or the order may be canceled, or you may end up
   selling the blanks on.

   `owes?`: the business has promised to pay for them, so the
   expectation may instead be about that promise -- offered as a third
   choice, which hands the pane to the payment sentence."
  [params owes?]
  ;; No default. Which of the two this is IS the question -- it is what
  ;; separates raw materials from merchandise -- so the control opens
  ;; unanswered rather than showing a choice the student never made.
  ;; (The confidence slider taught this lesson the expensive way: it read
  ;; 85% before anyone touched it and graded as unset.)
  ;; Since 2026-12-03 what the goods are FOR is said by `allows`, and
  ;; this is a forecast only: what the business expects them to sell
  ;; for, and how sure it is. It names no account. (An older record's
  ;; "use them up" purpose still reads; it is no longer offered.)
  (let [chosen (some-> (:action params) name)
        each   (get-in params [:receives :each])]
    [sentence-section :expectation "What the business expects of them:"
     [:div.purpose-content
      [:div.purpose-intent
      [:span "The business expects to "]
      [:select.inline-select
       {:value (or chosen "")
        :class (when-not chosen "unset")
        :on-change #(let [v (.. % -target -value)]
                      (if (= v "pay")
                        ;; The promise, not the goods: money the business
                        ;; provides. The pane becomes the payment sentence.
                        (do (state/update-assertion-parameter! :expects :action "provides")
                            (state/update-assertion-parameter! :expects :unit "monetary-unit")
                            (state/update-assertion-parameter! :expects :physical-item nil)
                            (state/update-assertion-parameter! :expects :creates-item nil)
                            (state/update-assertion-parameter! :expects :receives nil))
                        (do (state/update-assertion-parameter! :expects :action (not-empty v))
                            (state/update-assertion-parameter! :expects :unit (when (= v "provides") "physical-unit"))
                            (state/update-assertion-parameter! :expects :creates-item nil))))}
       [:option {:value ""} "do what?"]
       (when (or (forecast-met?) (= "provides" chosen))
         [:option {:value "provides"} "provide them to customers"])
       (when owes?
         [:option {:value "pay"} "pay what it owes for them"])]
      (when (= "provides" chosen)
        [:span
         [:span " for $"]
         [:input.inline-input.inline-number
          {:type "number" :min 0 :step "any"
           :value (if (some? each) each "")
           :placeholder "price"
           :on-change #(let [n (js/parseFloat (.. % -target -value))]
                         (state/update-assertion-parameter!
                           :expects :receives
                           (if (js/isNaN n)
                             {:unit "monetary-unit"}
                             {:unit "monetary-unit" :each n})))}]
         [:span " each"]])
      [remove-assertion-button :expects]]
      (when (= "provides" chosen)
        [:div.obligation-gloss.purpose-gloss
         "A forecast. It moves nothing and names no account; the record keeps it to compare with what the goods do sell for."])
      [:div.purpose-confidence
       [:span "How sure? "]
       [confidence-slider :expects (:confidence params) "not set"]]
      [pattern-note :expects params]]]))

(defn- render-money-expectation
  [params counterparty-name customer-profiles vendor-profiles is-prepaid? owes?]
  ;; Split around the unit, because "expects to receive what it paid for
  ;; WITH services WITH 95% confidence" has two `with`s doing different
  ;; jobs and reads as neither.
  ;; Which way it points follows the promise when the expectation has not
  ;; said: on a purchase on credit it is the business's own payment.
  (let [[before after] (cond (or (= "provides" (:action params))
                                 (and (nil? (:action params)) owes?))
                             ["The business expects to provide the" "it owes"]
                             is-prepaid?
                             ["The business expects to receive the" "it paid for"]
                             :else
                             ["The business expects to receive the" "it is owed"])]
    [sentence-section :expectation "What the business is not sure of:"
     [:div.expects-content
      ;; Show appropriate context based on transaction type
      (cond
        (and is-prepaid? vendor-profiles)
        [vendor-context-display counterparty-name vendor-profiles]

        (and (not is-prepaid?) customer-profiles)
        [customer-context-display counterparty-name customer-profiles])

      [:div.confidence-row
       [:span before " "]
       [inline-dropdown :expects :unit [{:value "monetary-unit" :label "cash"}
                                      {:value "physical-unit" :label "goods"}
                                      {:value "service-unit" :label "services"}]
        (:unit params) "what"]
       [:span " " after ", with "]
       [confidence-slider :expects (:confidence params)]
       [:span " confidence."]
       [remove-assertion-button :expects]]]]))

(defn- render-expects-section
  "Which expectation this is depends on what just moved.

   Goods in: what they are FOR. Anything else: how likely somebody
   else's future action is. One assertion, two sentences, because a
   student reading either should recognize what it says."
  [params counterparty-name customer-profiles vendor-profiles is-prepaid? buying-goods? owes?]
  (if (and buying-goods?
           ;; The forecast is first met in the Reporting lesson (Matt,
           ;; 2026-12-03). Before it, goods bought leave only the
           ;; payment to be sure or unsure of.
           (or owes? (forecast-met?) (= "physical-unit" (:unit params))))
    [render-purpose-section params owes?]
    [render-money-expectation params counterparty-name customer-profiles vendor-profiles is-prepaid? owes?]))

;; ==================== Calculation Builder Components ====================

(defn- calculation-input-field
  "Render a single input field for the calculation builder."
  [input-def current-value on-change]
  (let [{:keys [key label type required min max default options]} input-def
        input-key (keyword key)]
    [:div.calc-input-field
     [:label {:for (name input-key)} label
      (when required [:span.required " *"])]
     (case type
       :currency
       [:div.currency-input
        [:span.currency-symbol "$"]
        [:input {:type "number"
                 :id (name input-key)
                 :value (or current-value default "")
                 :min (or min 0)
                 :step "0.01"
                 :on-change #(on-change input-key (js/parseFloat (.. % -target -value)))}]]

       :number
       [:input {:type "number"
                :id (name input-key)
                :value (or current-value default "")
                :min (or min 1)
                :max (or max 100)
                :on-change #(on-change input-key (js/parseInt (.. % -target -value)))}]

       :dropdown
       (let [opts (or options [])
             ;; Handle both map format {:value, :label} and simple values
             get-value (fn [opt] (if (map? opt) (:value opt) opt))
             get-label (fn [opt] (if (map? opt) (:label opt) (str opt)))
             default-val (get-value (first opts))]
         [:select {:id (name input-key)
                   :value (or current-value default-val "")
                   :on-change #(let [v (.. % -target -value)
                                     ;; Parse numeric values
                                     parsed (js/parseInt v)]
                                 (on-change input-key (if (js/isNaN parsed) v parsed)))}
          (for [opt opts]
            ^{:key (get-value opt)}
            [:option {:value (get-value opt)} (get-label opt)])])

       :percentage
       [:div.percentage-input
        [:input {:type "number"
                 :id (name input-key)
                 :value (or current-value default "")
                 :min 0
                 :max 100
                 :step "0.01"
                 :on-change #(on-change input-key (js/parseFloat (.. % -target -value)))}]
        [:span.percentage-symbol "%"]]

       ;; Default to text input
       [:input {:type "text"
                :id (name input-key)
                :value (or current-value default "")
                :on-change #(on-change input-key (.. % -target -value))}])]))

(defn- chain-receivables
  "The open receivables in the record the problem is about, flattened out
   of the aged schedule the derivation sends back.

   Preferred over the simulation's own receivables wherever it exists: a
   practice problem is another company's books, and showing the student
   THEIR ledger beside a narrative about Summit Screen Works was showing
   two unrelated sets of debts as though they were one."
  []
  (vec (mapcat :items (get-in (state/derived-je) [:aged-receivables :rows]))))

(defn- bad-debt-calculation-display
  "Display the data-driven bad debt calculation from receivables."
  []
  (r/create-class
   {:component-did-mount
    (fn [_]
      ;; Fetch receivables when component mounts
      (api/fetch-receivables-summary!))

    :reagent-render
    (fn []
      (let [summary (state/receivables-summary)
            ;; The record the problem is about, where there is one. A
            ;; practice problem is another company's books, and this
            ;; panel used to show the student THEIR simulation ledger
            ;; beside a narrative about Summit Screen Works -- two
            ;; unrelated sets of debts presented as one.
            from-chain (chain-receivables)
            receivables (if (seq from-chain)
                          (mapv (fn [r] {:customer (:counterparty r)
                                         :amount (or (:amount r) 0)
                                         :confidence (or (:confidence r) 100)})
                                from-chain)
                          (:receivables summary []))
            total-ar (reduce + 0 (map :amount receivables))
            total-bad-debt (reduce + 0 (map (fn [r] (* (:amount r) (- 1 (/ (:confidence r) 100))))
                                            receivables))]
        [:div.bad-debt-calculation
         [:div.calc-educational-note
          [:p "Bad debt expense is calculated from the confidence levels you assigned when recording credit sales."]
          [:p.formula "Formula: Σ (Receivable Amount × (1 - Confidence))"]]

         (if (empty? receivables)
           [:div.no-receivables
            [:p "No outstanding receivables found."]
            [:p.hint "Complete some credit sales first to see bad debt calculation."]]

           [:div.receivables-table
            [:table
             [:thead
              [:tr
               [:th "Customer"]
               [:th "Amount"]
               [:th "Confidence"]
               [:th "Expected Loss"]]]
             [:tbody
              (for [{:keys [customer amount confidence]} receivables]
                (let [loss (* amount (- 1 (/ confidence 100)))]
                  ^{:key customer}
                  [:tr
                   [:td customer]
                   [:td.amount (str "$" (.toFixed amount 2))]
                   [:td.confidence (str confidence "%")]
                   [:td.loss (str "$" (.toFixed loss 2))]]))
              [:tr.total-row
               [:td "Total"]
               [:td.amount (str "$" (.toFixed total-ar 2))]
               [:td ""]
               [:td.loss.total (str "$" (.toFixed total-bad-debt 2))]]]]

            [:div.calc-result
             [:span.result-label "Bad Debt Expense: "]
             [:span.result-value (str "$" (.toFixed total-bad-debt 2))]
             ;; This panel used to compute a total and stop. Nothing ever
             ;; put it on the `reports` assertion, so the entry derived
             ;; with no amount every single time.
             [:button.calculate-btn
              {:on-click #(do (state/update-assertion-parameter! :reports :amount total-bad-debt)
                              (state/update-assertion-parameter! :reports :inputs {})
                              (api/derive-je!))}
              "Record this amount"]]])]))}))

(defn- aging-calculation-display
  "The aged schedule, with a rate against each class.

   The rates are the student's to set — that is the judgment the method
   asks for, and the textbook's exhibit hands them over as given. What
   the schedule produces is the ALLOWANCE the balance sheet should show,
   not the expense; the expense is the difference between that and what
   is already in the allowance, which is the step most often got
   backwards."
  []
  (let [rates (r/atom {:not-due 2 :d1-30 5 :d31-60 10 :d61-90 25 :over-90 40})
        existing (r/atom 0)]
    (fn []
      (let [aged (get-in (state/derived-je) [:aged-receivables])
            rows (:rows aged)
            priced (for [r rows
                         :let [rate (get @rates (keyword (:key r)) 0)]]
                     (assoc r :rate rate
                              :estimated (* (:total r) (/ rate 100))))
            required (reduce + 0 (map :estimated priced))
            total-ar (reduce + 0 (map :total rows))
            expense (- required @existing)]
        [:div.bad-debt-calculation
         [:div.calc-educational-note
          [:p "Sort what is owed by how late it is, and put a rate against each class. "
              "The longer an amount is past due, the less of it arrives."]
          [:p.formula "Formula: Σ (Amount in each class × that class's rate)"]]
         (if (empty? rows)
           [:div.no-receivables
            [:p "This business's record shows nothing owed to it."]]
           [:div.receivables-table
            [:p.aging-asof (str "Aged at " (:as-of aged) ".")]
            [:table
             [:thead
              [:tr [:th "Age class"] [:th "Amount"] [:th "Rate"] [:th "Estimated uncollectible"]]]
             [:tbody
              (doall
                (for [r priced]
                  ^{:key (str (:key r))}
                  [:tr {:class (when (zero? (:total r)) "empty-class")}
                   [:td (:label r)
                    (when (seq (:items r))
                      [:span.aging-who (str " — " (clojure.string/join ", " (map :counterparty (:items r))))])]
                   [:td.amount (format-currency (:total r))]
                   [:td.rate
                    [:input.inline-number
                     {:type "number" :min 0 :max 100 :step 1
                      :value (get @rates (keyword (:key r)) 0)
                      :on-change #(swap! rates assoc (keyword (:key r))
                                         (let [v (js/parseFloat (.. % -target -value))]
                                           (if (js/isNaN v) 0 v)))}]
                    [:span "%"]]
                   [:td.loss (format-currency (:estimated r))]]))
              [:tr.total-row
               [:td "Total"]
               [:td.amount (format-currency total-ar)]
               [:td ""]
               [:td.loss.total (format-currency required)]]]]
            [:div.aging-expense
             [:p [:strong "That is the allowance, not the expense."]
                 " The balance sheet should show " (format-currency required)
                 " in Allowance for Doubtful Accounts. What you record is the difference between that and what is already there."]
             [:div.aging-existing
              [:span "Already in the allowance: "]
              [:input.inline-number
               {:type "number" :step 1 :value @existing
                :on-change #(reset! existing (let [v (js/parseFloat (.. % -target -value))]
                                               (if (js/isNaN v) 0 v)))}]]
             [:div.calc-result
              [:span.result-label "Bad Debt Expense: "]
              [:span.result-value (format-currency expense)]
              [:button.calculate-btn
               {:on-click #(do (state/update-assertion-parameter! :reports :amount expense)
                               ;; The rates are the judgment this method
                               ;; asks for, so they go on the record with
                               ;; the figure they produced.
                               (state/update-assertion-parameter!
                                 :reports :inputs {:rates @rates :existing-allowance @existing})
                               (api/derive-je!))}
               "Record this amount"]]]])]))))

(defn- percent-of-sales-display
  "Percent of sales, with the sales read off the record.

   The student enters a rate and nothing else. What was sold on credit
   this period is a fact the chain holds — typing it in again invited a
   slip that was consistent with itself and so could not be checked, and
   left this the one method of the three that did not consult the
   record."
  []
  (let [pct (r/atom nil)]
    (fn []
      (let [cs    (get-in (state/derived-je) [:credit-sales])
            total (:total cs 0)
            rate  (or @pct 0)
            expense (* total (/ rate 100))]
        [:div.bad-debt-calculation
         [:div.calc-educational-note
          [:p "Ask what share of THIS period's credit sales will not arrive, and book that as the expense. "
              "It does not look at what is already in the allowance — whatever is there stays, and this is added to it."]
          [:p.formula "Formula: Credit Sales × Bad Debt %"]]
         (if (or (nil? cs) (not (pos? total)))
           [:div.no-receivables
            [:p "This business's record shows no sales made on credit."]]
           [:div.receivables-table
            [:table
             [:thead [:tr [:th "Sold on credit"] [:th "Date"] [:th "Amount"]]]
             [:tbody
              (doall
                (for [i (:items cs)]
                  ^{:key (:id i)}
                  [:tr [:td (:counterparty i)]
                       [:td (:date i)]
                       [:td.amount (format-currency (:amount i))]]))
              [:tr.total-row
               [:td "Credit sales to " (:as-of cs)]
               [:td ""]
               [:td.amount.total (format-currency total)]]]]
            [:div.aging-existing
             ;; No worked example in the placeholder. The textbook's 0.6%
             ;; is a figure for a company selling $400,000 on credit; on
             ;; this shop's $400 it gives $2.40, against an aged schedule
             ;; asking for a hundred times that. The rate comes from a
             ;; business's own experience, and that IS the judgment.
             [:span "Share of those sales expected not to arrive: "]
             [:input.inline-number
              {:type "number" :min 0 :max 100 :step 0.1
               :placeholder "%"
               :value (or @pct "")
               :on-change #(reset! pct (let [v (js/parseFloat (.. % -target -value))]
                                         (if (js/isNaN v) nil v)))}]
             [:span "%"]]
            [:div.calc-result
             [:span.result-label "Bad Debt Expense: "]
             [:span.result-value (format-currency expense)]
             [:button.calculate-btn
              {:disabled (nil? @pct)
               :on-click #(do (state/update-assertion-parameter! :reports :amount expense)
                              (state/update-assertion-parameter!
                                :reports :inputs {:bad-debt-percent @pct})
                              (api/derive-je!))}
              "Record this amount"]]])]))))

(defn- formula-builder
  "Interactive formula builder for calculations like depreciation."
  [basis]
  (let [schemas (state/calculation-schemas)
        schema (get schemas (keyword basis))
        inputs (state/calculation-inputs)
        result (state/calculation-result)]
    (if (nil? schema)
      [:div.loading-schema "Loading calculation schema..."]
      [:div.formula-builder
       ;; Formula display
       [:div.formula-display
        [:span.formula-label "Formula: "]
        [:span.formula (:formula-display schema)]]

       ;; Input fields
       [:div.calc-inputs
        (for [input-def (:inputs schema)]
          ^{:key (:key input-def)}
          [calculation-input-field
           input-def
           (get inputs (keyword (:key input-def)))
           (fn [k v] (state/set-calculation-input! k v))])]

       ;; Calculate button
       [:div.calc-actions
        [:button.calculate-btn
         {:on-click #(api/calculate!
                      basis
                      inputs
                      (fn [response]
                        (state/set-calculation-result! response)
                        ;; Also update the assertion parameter with calculated value
                        (when-let [amount (:value response)]
                          (state/update-assertion-parameter! :reports :amount amount)
                          ;; And what produced it. A figure nobody can
                          ;; reconstruct is a figure nobody can audit —
                          ;; and the derivation checks the entry against
                          ;; these, so they have to be on the record.
                          (state/update-assertion-parameter! :reports :inputs inputs))
                        ;; ...and WHICH asset was written down, where the
                        ;; calculation asked. Depreciation and amortization
                        ;; are the same arithmetic; only the asset differs,
                        ;; and the record already knows whether that asset
                        ;; has physical substance.
                        (when-let [item (:physical-item inputs)]
                          (state/update-assertion-parameter! :reports :physical-item item))))}
         "Calculate"]]

       ;; Result display
       (when result
         [:div.calc-result
          {:class (when (:error result) "error")}
          (if (:error result)
            [:span.error-message (:error result)]
            [:div
             [:span.result-label (:result-label schema) ": "]
             [:span.result-value (or (:display result)
                                     (str "$" (.toFixed (:value result) 2)))]])])])))

(defn- calculation-builder
  "Main calculation builder component - shows appropriate UI based on basis type."
  [basis]
  (r/create-class
   {:component-did-mount
    (fn [_]
      ;; Fetch calculation schemas when component mounts
      (api/fetch-calculation-schemas!))

    :reagent-render
    (fn [basis]
      (when basis
        (let [simple-bases #{"earned" "cash-received" "cash-paid"}]
          (when-not (simple-bases basis)
            [:div.calculation-builder
             [:h4 "Calculate Amount"]
             (case basis
               "estimation" [bad-debt-calculation-display]
               "aging" [aging-calculation-display]
               "percent-of-sales" [percent-of-sales-display]
               ;; All others use the formula builder
               [formula-builder basis])]))))}))

(defn- render-reports-section
  "Render the 'reports' recognition section."
  [params]
  (let [category-options [{:value "revenue" :label "Revenue"}
                          {:value "expense" :label "Expense"}
                          {:value "gain" :label "Gain"}
                          {:value "loss" :label "Loss"}
                          ;; A dividend: not earned, not incurred, but
                          ;; declared -- a distribution to the owners.
                          {:value "distribution" :label "Distribution (dividend)"}]
        basis-options [{:value "earned" :label "Performance obligation satisfied"}
                       {:value "cash-received" :label "Equal to cash received"}
                       {:value "cash-paid" :label "Equal to cash paid"}
                       {:value "systematic-allocation" :label "This period's share of an asset's useful life (depreciation)"}
                       {:value "estimation" :label "Estimation from recorded confidences (bad debt)"}
                       {:value "aging" :label "Aging of receivables (bad debt)"}
                       {:value "percent-of-sales" :label "Percent of credit sales (bad debt)"}
                       {:value "time-based" :label "This period's share of a prepayment's term"}
                       {:value "accrual" :label "Accrual over time (wages, interest)"}
                       {:value "declared" :label "Declared by the board (dividend)"}]
        selected-basis (:basis params)
        ;; A report selects what it is about: the events in the record an
        ;; adjustment can read (SELECTION-AND-CALCULATION.org, step 4).
        sources   (:sources (state/derived-je))
        working   (:working (state/derived-je))
        source-bases #{"time-based" "systematic-allocation"}]
    [:div.reports-section
     [sentence-section :recognition "Recognition:"
      [:div.reports-content
       [:span "The business reports "]
       [inline-dropdown :reports :category category-options (:category params) "type"]
       ;; The amount, typed or calculated. A calculation below writes it
       ;; here; a narrative that states the figure (two days of wages)
       ;; has nothing to calculate, and the student types it.
       [:span " of $"]
       [inline-number-input :reports :amount (:amount params) "amount"]
       (when (seq sources)
         [:span
          [:span " from "]
          [inline-dropdown :reports :source
           (for [s sources] {:value (:id s) :label (:label s)})
           (:source params) "which event?"]])
       [:span " worked out as "]
       [inline-dropdown :reports :basis basis-options selected-basis "method"]
       [remove-assertion-button :reports]]]

     ;; The facts the share is worked out from, read off the selected
     ;; event -- not the figure. The student does the arithmetic, and the
     ;; entry says whether it came out right.
     (cond
       (and (source-bases selected-basis) (seq working))
       [:div.calculation-builder
        [:h4 "What the record says"]
        (for [[i line] (map-indexed vector working)]
          ^{:key i} [:p.rp-working line])]

       (and (source-bases selected-basis) (seq sources))
       [:div.calculation-builder
        [:p.rp-working "Say which event this report is about, and the record will show what it says."]]

       selected-basis
       [calculation-builder selected-basis])]))

(defn- focus-new-assertion-input!
  "Put the cursor where the student is about to type.

   Adding an assertion appends a fragment whose fields are empty, so the
   first empty control in the sentence is the one just added. A number
   field is preferred over a dropdown, because the quantity is what
   actually has to be typed -- everything else can be picked.

   Tried twice: once after the render that adds the fragment, and again
   shortly after, because closing the menu is a second render and the
   field may not exist for the first attempt. Only ever moves TO an
   empty field, and never moves when the cursor is already on the field
   it would choose -- so it cannot interrupt someone mid-number."
  []
  (let [move! (fn []
                (when-let [root (.querySelector js/document ".sentence-container")]
                  (let [controls (array-seq (.querySelectorAll root "input, select"))
                        empty?   (fn [c] (str/blank? (.-value c)))
                        number?  (fn [c] (= "number" (.-type c)))
                        target   (or (first (filter #(and (empty? %) (number? %)) controls))
                                     (first (filter empty? controls)))]
                    (when (and target (not (identical? target (.-activeElement js/document))))
                      (.focus target)))))]
    (r/after-render move!)
    (js/setTimeout move! 60)))

(defn- add-assertion!
  "Add an assertion to the sentence and put the cursor in its first
   empty field. Every route into the menu goes through here so none of
   them can forget the focus."
  ([code] (add-assertion! code nil))
  ([code unit]
   (state/toggle-assertion! code)
   (when unit (state/update-assertion-parameter! code :unit unit))
   ;; Recorded, not asked for: a service is one service, and the
   ;; classification wants the quantity even though the student has
   ;; nothing to decide about it.
   (when (= unit "service-unit")
     (state/update-assertion-parameter! code :quantity 1))
   (auto-populate-assertion! code)
   (focus-new-assertion-input!)))

(def held-codes
  "The old per-kind production words. Their templates are held back
   from the drill (labor costed into product is 2102's), so neither the
   menu, the orientation nor the check-in shows them."
  #{:consumes-inventory :consumes-supplies :consumes-labor :creates-finished-goods})

(def unit-kind-level
  "The lesson at which each kind of thing first appears in a served
   problem, read off transaction-templates' :required-assertions (a
   Clojure query over them; rerun it if templates move). Kinds absent
   here are open from the start."
  {"monetary-unit" 0
   "physical-unit" 0
   "service-unit" 0
   "intellectual-property" 3
   "effort-unit" 2
   "ownership-units" 6})

(defn- add-assertion-menu
  "Menu to add new assertions to the sentence."
  [_selected-assertions _available-assertions]
  (let [show-menu? (r/atom false)
        sub-menu (r/atom nil)]
    (fn [selected-assertions available-assertions]
      (let [;; During the walkthrough only the assertions in play are on
            ;; offer. Meeting four at once and sorting them out later is
            ;; the thing the episode structure exists to avoid.
            palette (state/walkthrough-palette)
            ;; Flatten available assertions and filter out already selected
            ;; The old per-kind production words belong to templates the
            ;; drill holds back (labor costed into product is 2102's);
            ;; the orientation hides them and so does the menu.
            all-assertions (for [[_domain assertions] available-assertions
                                 assertion assertions
                                 :when (and (not (contains? selected-assertions (keyword (:code assertion))))
                                            (not (contains? held-codes (keyword (:code assertion))))
                                            (or (nil? palette)
                                                (contains? palette (keyword (:code assertion)))))]
                             assertion)
            ;; Assertions that need unit-type sub-menu
            needs-unit-sub? #{"provides" "receives"}
            ;; Kinds of thing unlock as the lessons reach them, like the
            ;; words do: cash, physical units and a service from the
            ;; first lesson (the printer service is a Level 0 problem),
            ;; intellectual property with the design purchase at Level 2,
            ;; ownership units with the owner at Level 6. The templates
            ;; are the source: see unit-kind-level.
            level (or (state/current-level) 0)
            ;; The walkthrough is scoped by its episodes, not by the
            ;; student's level: its narration says which kind to choose
            ;; (ownership units on day one, intellectual property for the
            ;; design), so every kind is on offer while it runs.
            kind-open? (fn [kind] (or (some? palette)
                                      (>= level (get unit-kind-level kind 0))))]
        [:div.add-assertion-menu
         [:button.add-assertion-button
          {:on-click #(do (swap! show-menu? not)
                          (reset! sub-menu nil))}
          (if @show-menu? "Cancel" "+ Add Assertion")]
         (when @show-menu?
           [:div.assertion-menu-dropdown
            ;; Sub-menu: choose unit type for provides/receives
            (when-let [assertion-code @sub-menu]
              [:div.sub-menu-options
               [:button.menu-item.sub-menu-back
                {:on-click #(reset! sub-menu nil)}
                (str "\u2190 " (if (= assertion-code "provides") "Provides" "Receives"))]
               [:button.menu-item
                {:on-click #(do
                             (add-assertion! assertion-code "monetary-unit")
                             (reset! sub-menu nil)
                             (reset! show-menu? false))}
                "cash"]
               [:button.menu-item
                {:on-click #(do
                             (add-assertion! assertion-code "physical-unit")
                             (reset! sub-menu nil)
                             (reset! show-menu? false))}
                "physical units"]
               (when (kind-open? "ownership-units")
                 [:button.menu-item
                  {:on-click #(do
                               (add-assertion! assertion-code "ownership-units")
                               (reset! sub-menu nil)
                               (reset! show-menu? false))}
                  "ownership units"])
               ;; Work done for the business: used up as it is done.
               (when (and (= "receives" (name assertion-code))
                          (kind-open? "service-unit"))
                 [:button.menu-item
                  {:on-click #(do
                               (add-assertion! assertion-code "service-unit")
                               (reset! sub-menu nil)
                               (reset! show-menu? false))}
                  "a service"])
               ;; Somebody's hours, paid for: what a design made in-house
               ;; costs. Counted, unlike a service, because the narrative
               ;; says how many.
               (when (and (= "receives" (name assertion-code))
                          (kind-open? "effort-unit"))
                 [:button.menu-item
                  {:on-click #(do
                               (add-assertion! assertion-code "effort-unit")
                               (reset! sub-menu nil)
                               (reset! show-menu? false))}
                  "labor"])
               ;; A right with no physical substance. Its own
               ;; denomination, because that absence is the whole of what
               ;; makes an asset intangible rather than equipment.
               (when (and (= "receives" (name assertion-code))
                          (kind-open? "intellectual-property"))
                 [:button.menu-item
                  {:on-click #(do
                               (add-assertion! assertion-code "intellectual-property")
                               (reset! sub-menu nil)
                               (reset! show-menu? false))}
                  "intellectual property"])])

            ;; Main menu: list available assertions
            (when-not @sub-menu
              (doall
               (for [assertion all-assertions]
                 ^{:key (:code assertion)}
                 [:button.menu-item
                  {:on-click (if (needs-unit-sub? (:code assertion))
                               #(reset! sub-menu (:code assertion))
                               #(do
                                 (add-assertion! (:code assertion))
                                 (reset! show-menu? false)))
                   :title (:description assertion)}
                  (:label assertion)])))])]))))

(defn walkthrough-start-button
  "Enter the walkthrough. It teaches; the drill still certifies, so this
   is always optional and always leavable."
  []
  (when-not (state/walkthrough-active?)
    [:button.wt-start
     {:on-click #(do (state/start-walkthrough! 0)
                     ;; The walkthrough needs the vocabulary its later
                     ;; episodes use; the palette still decides what is
                     ;; offered at each step.
                     (api/fetch-assertions! episodes/assertion-level))
      :title "Work through SP's first year one step at a time"}
     "Walk me through it"]))

(defn- event-summary
  "One line for one event in the chain: the date, what moved, and what
   the event said beyond that."
  [ev]
  (let [flow (fn [v] (let [fs (cond (nil? v) [] (sequential? v) v :else [v])]
                       (clojure.string/join " + "
                         (for [f fs]
                           (cond (= "monetary-unit" (:unit f)) (str "$" (:quantity f))
                                 (= "ownership-units" (:unit f)) (if (:quantity f) (str (:quantity f) " ownership units") "ownership units")
                                 ;; A service the record names reads better
                                 ;; than "a service" -- and an adjusting
                                 ;; entry points back at it by name.
                                 (= "service-unit" (:unit f)) (or (:service-item f) "a service")
                                 :else (str (:quantity f) " " (or (:physical-item f) "?")))))))
        bits (cond-> []
               (:receives ev) (conj (str "received " (flow (:receives ev))))
               (:provides ev) (conj (str "provided " (flow (:provides ev))))
               (:consumes ev) (conj (str "used up " (flow (:consumes ev))))
               (:creates ev)  (conj (str "made " (flow (:creates ev))))
               (:has-counterparty ev) (conj (str "with " (get-in ev [:has-counterparty :name])))
               (:allows ev) (conj (if-let [act (get-in ev [:allows :action])]
                                    ;; a stock: the goods allow their own sale or use
                                    (str "allows: " (if (= "consumes" act) "consuming these" "providing these for money")
                                         (when-let [n (get-in ev [:allows :is-restricted-by :quantity])] (str ", up to " n)))
                                    (str "allows: "
                                         (clojure.string/join " and " (or (seq (get-in ev [:allows :consumes-items]))
                                                                          (some-> (get-in ev [:allows :consumes-item]) vector)))
                                         " → " (get-in ev [:allows :creates-item]))))
               (:requires ev) (conj (str "requires: " (if (= "receives" (get-in ev [:requires :action])) "to receive " "to provide ")
                                         (flow (:requires ev))
                                         (when-let [d (get-in ev [:requires :due-date])] (str " by " d))))
               (:expects ev) (conj (str "expects, " (get-in ev [:expects :confidence]) "% sure"))
               (:is-allowed-by ev) (conj (str "allowed by " (get-in ev [:is-allowed-by :capacity]))))]
    (str (or (get-in ev [:has-date :date]) "—") ": " (clojure.string/join "; " bits))))

(defn- chain-contents
  "The chain itself: everything the business has said so far, then what
   that leaves on hand, batch by batch, so that a goods-out line has
   something visible to point at."
  [events]
  ;; A walkthrough step may ask the student to point at the event that
  ;; decided today's account. Then, and only then, the events are
  ;; clickable; the pick lives on the walkthrough, not in the sentence.
  (let [wt     (state/walkthrough)
        st     (when wt (episodes/step (:episode wt) (:step wt)))
        target (when (= :pick-event (get-in st [:do :kind]))
                 (set (map name (get-in st [:do :event-ids]))))
        picked (:picked wt)]
    [:div.chain-contents
     (if (seq events)
       [:ol.chain-events
        (doall
          (for [[i ev] (map-indexed vector events)]
            (let [id (some-> (:has-identifier ev) name)]
              ^{:key (str "chain-" i)}
              [:li.chain-event
               {:class (clojure.string/join " "
                         (cond-> []
                           target (conj "pickable")
                           (and target id (= id picked) (contains? target id)) (conj "picked")
                           (and target id (= id picked) (not (contains? target id))) (conj "wrong")))
                :title (when target "Is this the event that decided today's account?")
                :on-click (when (and target id) #(state/pick-walkthrough-event! id))}
               (when id [:span.chain-id (str id " ")])
               (event-summary ev)])))]
       [:p.chain-empty "Nothing yet. The first thing you say starts it."])
     (when-let [hs (seq (:holdings (state/derived-je)))]
       [:div.chain-holdings
        [:h5 "On hand, by batch"]
        (doall
          (for [[i h] (map-indexed vector hs)]
            ^{:key (str "hold-" i)}
            [:div.chain-holding
             (str (:left h) " " (name (:item h)) " from " (:id h) " (" (:date h)
                  (when (:unit-cost h) (str ", " (format-currency (:unit-cost h)) " each")) ")")]))])]))

(defn chain-panel
  "The business's books so far, as a panel of its own: the record the
   entry is a reading of, and the place a later event's reason lives.

   Its own card rather than another paragraph of the narrative, because
   it is a different kind of thing from the transaction being read --
   standing context, not today's news. Pass {:collapsed? true} where it
   is reference the student opens when they want it; the drill does, so
   that the transaction reads first."
  [_events _title & [{:keys [collapsed?]}]]
  (let [open? (r/atom (not collapsed?))]
    (fn [events title & _]
      (let [n (count events)]
        [:div.chain-panel {:class (when @open? "open")}
         [:button.chain-toggle
          {:type "button"
           :on-click #(do (when-not @open?
                            (api/note! :chain-opened (:id (state/current-problem))
                                       {:events (count events)}))
                          (swap! open? not))
           :aria-expanded (str @open?)}
          [:span.chain-toggle-marker (if @open? "▾" "▸")]
          [:span.chain-toggle-title title]
          [:span.chain-toggle-count (str n " event" (when (not= 1 n) "s"))]]
         (when @open?
           [chain-contents events])]))))

(defn walkthrough-panel
  "One step at a time: a sentence, one thing to do, and a sentence reading
   back what appeared.

   The `then` text is withheld until the student has actually done the
   thing, because it talks about what is now on screen. Advancing is
   blocked until then -- not to police them, but because the explanation
   makes no sense before the action."
  []
  (when (state/walkthrough-active?)
    (let [{:keys [episode step]} (state/walkthrough)
          ep       (episodes/episode episode)
          st       (episodes/step episode step)
          selected (state/selected-assertions)
          wt       (state/walkthrough)
          done?    (episodes/step-complete? st selected wt)
          last?    (and (= (inc step) (episodes/step-count episode))
                        (= (inc episode) (episodes/episode-count)))]
      ;; Keep the palette in step with the episode.
      (when (not= (state/walkthrough-palette) (:palette ep))
        (state/set-walkthrough-palette! (:palette ep)))
      [:div.walkthrough
       [:div.wt-head
        [:span.wt-episode (str "Episode " (inc episode) " — " (:title ep))]
        [:span.wt-progress (str "step " (inc step) " of " (episodes/step-count episode))]]

       ;; The last step's closing line stays, grayed, until this step is
       ;; done: a student who clicks Next before reading it can still.
       (when (and (not done?) (pos? step))
         (when-let [prev (:then (episodes/step episode (dec step)))]
           [:p.wt-then.wt-then-previous prev]))

       [:p.wt-say (:say st)]

       ;; A one-question check: the options are buttons, the pick lives on
       ;; the walkthrough like an event pick does.
       (when (= :choose (get-in st [:do :kind]))
         [:div.wt-choices
          (doall
            (for [[i o] (map-indexed vector (get-in st [:do :options]))]
              ^{:key (str "wtc-" i)}
              [:button.wt-choice
               {:class (cond (and (= i (:picked wt)) done?) "right"
                             (= i (:picked wt)) "wrong")
                :disabled done?
                :on-click #(state/pick-walkthrough-event! i)}
               o]))])

       (when (and (:do st) (not done?))
         [:p.wt-todo
          (case (:kind (:do st))
            :set-date "Add the date to continue."
            :remove   (str "Switch " (some-> (:code (:do st)) name) " off -- and leave it off -- to continue.")
            :read     "Have a look, then carry on."
            :assert   (str "Add " (some-> (:code (:do st)) name) " to continue.")
            :pick-event "Click the event in the chain to continue."
            :choose   "Pick an answer to continue."
            nil)])

       ;; A wrong pick gets a nudge, not a reveal: the point of the step
       ;; is that the student finds it.
       (when (and (contains? #{:pick-event :choose} (get-in st [:do :kind])) (some? (:picked wt)) (not done?))
         [:p.wt-miss (:miss st)])

       (when (and done? (:then st))
         [:p.wt-then (:then st)])

       [:div.wt-actions
        [:button.wt-next
         {:disabled (not done?)
          :title (when-not done? "Do the step first — the explanation is about what appears when you do.")
          :on-click #(if last?
                       (do (state/end-walkthrough!)
                           (api/fetch-assertions! (state/current-level)))
                       ;; An episode builds ONE entry across its steps --
                       ;; date, then what came in, then who. Clearing
                       ;; between steps would throw away the entry the
                       ;; student is assembling, so it happens only when
                       ;; the episode changes.
                       (let [ep-before episode
                             built     (state/selected-assertions)]
                         (state/advance-step! (episodes/step-count episode)
                                              (episodes/episode-count))
                         (let [{ep-now :episode st-now :step} (state/walkthrough)
                               next-step (episodes/step ep-now st-now)]
                           (cond
                             ;; The episode just finished becomes part of the
                             ;; chain the next one is read against: blank
                             ;; shirts are inventory because of what was said
                             ;; about the printer an episode ago.
                             (not= ep-before ep-now)
                             (do (state/remember-walkthrough-event! built (episodes/event-id-for (episodes/episode ep-before)))
                                 (state/clear-selections!)
                                 (api/derive-je!))
                             ;; A second event inside the same episode: what
                             ;; was built so far joins the chain under the
                             ;; episode's id, and the builder starts again.
                             (:new-event next-step)
                             (do (state/remember-walkthrough-event! built (:id (episodes/episode ep-before)))
                                 (state/clear-selections!)
                                 (api/derive-je!))))))}
         ;; One label for one action. It used to say "Continue" on steps
         ;; without a closing line and "Next" on steps with one, which
         ;; made the same button look like two different controls.
         (if last? "Finish" "Next")]
        [:button.wt-leave
         {:on-click #(do (state/end-walkthrough!)
                         ;; Put the student's own vocabulary back.
                         (api/fetch-assertions! (state/current-level)))}
         "Leave the walkthrough"]]])))

(declare costing-step)

(defn sentence-builder
  "Main sentence builder component - builds assertions as natural language."
  []
  (let [selected (state/selected-assertions)
        available (state/available-assertions)
        problem (state/current-problem)
        counterparty-name (get-in selected [:has-counterparty :name])
        customer-profiles (get-in problem [:customer-profiles])
        vendor-profiles (get-in problem [:vendor-profiles])
        ;; Determine transaction type based on what SP provides/receives
        ;; Purchase: SP receives (goods) without providing (goods) - may provide cash
        ;; Prepaid expense: SP provides (cash) and expects to receive services
        is-purchase? (and (contains? selected :receives)
                          (not (contains? selected :provides)))
        ;; Prepaid: SP provides monetary-unit (cash) and expects to receive something
        is-prepaid? (and (contains? selected :provides)
                         (= (get-in selected [:provides :unit]) "monetary-unit")
                         (contains? selected :expects))]
    [:div.sentence-builder
     [:h2 "Build Your Assertion"]

     ;; Main sentence section
     [:div.sentence-container
      ;; Date fragment (always starts the sentence if present)
      (when (contains? selected :has-date)
        [:div.main-sentence
         [:span "On "]
         [inline-date-input :has-date :date (get-in selected [:has-date :date])]
         ;; The subject is the business, not SP (see the other builder).
         [:span ", the business "]

         ;; Provides fragment
         (when (contains? selected :provides)
           [render-provides-fragment (:provides selected)])

         ;; Counterparty after provides
         (when (and (contains? selected :provides)
                    (contains? selected :has-counterparty))
           [render-counterparty-fragment (:has-counterparty selected) "to"])

         ;; Receives fragment
         (when (contains? selected :receives)
           [:span
            (when (contains? selected :provides) [:span.connector " and "])
            [render-receives-fragment (:receives selected)]])

         ;; Counterparty after receives (if no provides)
         (when (and (not (contains? selected :provides))
                    (contains? selected :receives)
                    (contains? selected :has-counterparty))
           [render-counterparty-fragment (:has-counterparty selected) "from"])

         ;; Standalone counterparty (if neither provides nor receives yet)
         (when (and (contains? selected :has-counterparty)
                    (not (contains? selected :provides))
                    (not (contains? selected :receives)))
           [render-counterparty-fragment (:has-counterparty selected) "transacts with"])

         [:span "."]])

      ;; If no date selected, show placeholder
      (when-not (contains? selected :has-date)
        [:div.sentence-placeholder
         [:span.placeholder-text "Start by adding assertions to build your sentence..."]])

      ;; The panes under the sentence -- what this obliges, what the
      ;; business expects, what it makes possible -- in the order the
      ;; student added them. The sentence itself keeps one fixed shape;
      ;; the panes are where a new one used to land above an old one and
      ;; had to be hunted for. Anything set without being added (a worked
      ;; example, a restored round) falls back to the fixed order.
      (let [sections
            {:requires        [render-requires-section (:requires selected) counterparty-name is-purchase?]
             :expects         [render-expects-section (:expects selected) counterparty-name
                               customer-profiles vendor-profiles is-prepaid?
                               ;; Goods came in: this expectation is about
                               ;; them -- unless `allows` already says what
                               ;; they are for (a printer), or the student
                               ;; has chosen to rate the payment instead.
                               ;; Then it can only be about money.
                               (and (or (= "physical-unit" (get-in selected [:receives :unit]))
                                        ;; ...or made: what the business means to
                                        ;; do with what it printed (Matt, 2026-10-08).
                                        (and (contains? selected :creates)
                                             (not (contains? selected :receives))))
                                    ;; a machine's `allows` leaves nothing to
                                    ;; forecast; a stock's does not displace it
                                    (or (not (contains? selected :allows))
                                        (get-in selected [:allows :action]))
                                    (not= "monetary-unit" (get-in selected [:expects :unit])))
                               ;; Bought on credit: the business owes for them.
                               (= "provides" (get-in selected [:requires :action]))]
             :consumes        [render-transformation-section :consumes "This consumes:"]
             :creates         [render-transformation-section :creates "This creates:"]
             :allows          [render-allows-section (:allows selected)]
             :is-allowed-by   [render-is-allowed-by-section (:is-allowed-by selected)]
             :is-required-by  [render-legal-framework-section :is-required-by (:is-required-by selected)]
             :is-protected-by [render-legal-framework-section :is-protected-by (:is-protected-by selected)]
             :fulfills        [render-fulfills-section (:fulfills selected)]
             :reports         [render-reports-section (:reports selected)]}
            fixed [:requires :expects :consumes :creates :allows :is-allowed-by
                   :is-required-by :is-protected-by :fulfills :reports]
            added (filterv (set (keys sections)) (state/selection-order))
            shown (concat added (remove (set added) fixed))]
        (doall
          (for [code shown
                :when (contains? selected code)]
            (with-meta (get sections code) {:key (name code)}))))]

     ;; Add assertion menu
     [add-assertion-menu selected available]

     ;; The sentence's second act. A correct sale has recognized its
     ;; revenue; costing what went out is the student's next action, so
     ;; it belongs here, under the sentence, and not among the results.
     (when (= :correct (keyword (:status (state/feedback))))
       [costing-step])]))

;; ==================== Assertion Linkage Display ====================

(defn- format-provenance-code
  "One assertion in a line's provenance, with the parameters that made it
   apply: `provides (physical-unit, printed-tshirts)`."
  [code params]
  (let [parts (cond-> []
                (:unit params)          (conj (:unit params))
                (:physical-item params) (conj (:physical-item params))
                (:name params)          (conj (:name params)))]
    (if (seq parts)
      (str (name code) " (" (str/join ", " parts) ")")
      (name code))))

(declare format-currency)

;; Lines about particular goods name them once an entry has more than one
;; such line: blank shirts and ink leaving Raw Materials, and the Night
;; Owl shirts entering Finished Goods (Matt, 2026-10-08).
(defn- repeated-account-item [line lines]
  (when (and (:item line)
             (< 1 (count (filter :item lines))))
    (:item line)))

(defn derived-je-panel
  "Dual fluency: the journal entry derived live from the student's own
   assertions, rule by rule. Faithful (wrong assertions produce wrong
   entries without comment), partial where underspecified (the missing
   side is a prompt, not an error), and honest about what double-entry
   cannot see (recorded -- but not reflected). Clicking a line reveals
   the rulebook rule that produced it and highlights the producing
   assertions.

   Takes an optional {:costing component}. A sale derives two entries --
   the revenue recognition, which balances on its own, and the cost
   recognition, which cannot be priced until the student says which
   goods went out. Given a costing component, it is placed BETWEEN them:
   the revenue entry stands complete, then the question, then the lines
   the question is about. Its presence also silences the per-line notes
   on those lines, which would otherwise repeat the panel's own text
   twice, a centimeter below it."
  [& _]
  (let [expanded (r/atom nil)
        ;; The provenance column and the context line: the densest text
        ;; on the screen, and read by the student who asks for it.
        show-why? (r/atom false)]
    (fn [& [{:keys [costing provisional?]}]]
      (when-let [d (state/derived-je)]
        (let [{:keys [lines placeholders context not-reflected totals unsupported]} d
              ;; Where the cost entry begins: the first line the record
              ;; cannot price until a lot is named.
              costing-at (when costing
                           (first (keep-indexed #(when (:needs-lot? %2) %1) lines)))]
          [:div.derived-je
           ;; You can only provide what you have. Said before the entry,
           ;; because no journal entry is the right answer to giving away
           ;; something SP does not hold.
           (when (seq unsupported)
             [:div.dj-unsupported
              (doall
                (for [[i u] (map-indexed vector unsupported)]
                  ^{:key (str "unsup-" i)}
                  [:div.dj-unsupported-row
                   [:span.dj-unsupported-mark "!"]
                   [:span.dj-unsupported-text (:message u)]]))])
           [:div.dj-header
            [:h4 (if provisional?
                   "What your assertions produce so far"
                   "What your assertions produce")]
            ;; The "Explore" toggle stood here. It switched on the thing
            ;; that is now simply how the panel behaves -- and being a
            ;; toggle nobody found, it mostly did not happen at all.
            (when provisional?
              [:span.dj-live "updates as you build — nothing is recorded until you submit"])
            (when (seq lines)
              [:button.dj-why-btn
               {:on-click #(swap! show-why? not)
                :title "Show which assertions produced each line"}
               (if @show-why? "Hide the reasons" "Why these accounts?")])]

           (if (and (empty? lines) (empty? placeholders))
             [:p.dj-empty "No journal-entry lines yet -- nothing in the rulebook matches these assertions."]
             [:table.dj-table
              [:tbody
               (doall
                 (for [[i line] (map-indexed vector lines)]
                   (let [open? (= @expanded i)]
                     ^{:key (str "dj-" i)}
                     [:<>
                      ;; The revenue entry above is finished and balances.
                      ;; What follows is the part that does not, and this
                      ;; is the question standing between them.
                      (when (= i costing-at)
                        [:tr.dj-interleave
                         [:td.dj-interleave-cell {:colSpan 4} costing]])
                      [:tr.dj-line
                       {:class (str (:side line) (when open? " open"))
                        :on-click #(let [now (if open? nil i)]
                                     (reset! expanded now)
                                     ;; Opening a line is a student asking
                                     ;; WHY this account -- the single
                                     ;; clearest signal that they are
                                     ;; reading the derivation rather
                                     ;; than the verdict.
                                     (when now
                                       (api/note! :line-opened
                                                  (:id (state/current-problem))
                                                  {:account (:account line)
                                                   :side (name (:side line))
                                                   :rule (:rule-id line)
                                                   :provenance (mapv name (:provenance line))}))
                                     (state/set-je-highlight!
                                       (if now
                                         (set (map keyword (:provenance line)))
                                         #{})))}
                       [:td.dj-drcr (if (= "debit" (:side line)) "DR" "CR")]
                       [:td.dj-account {:class (:side line)}
                        (:account line)
                        (when-let [it (repeated-account-item line lines)]
                          [:span.dj-item (str " — " it)])
                        (when-let [el (:entry-label line)]
                          [:span.dj-entry-label el])]
                       [:td.dj-amount {:class (when (:unresolved? line) "dj-unpriced")
                                       :title (:unresolved-reason line)}
                        (if-let [a (:amount line)]
                          (format-currency a)
                          "—")]
                       ;; With the parameters that made each assertion
                       ;; apply, so this column says the same thing as
                       ;; the entry above it rather than an abbreviation.
                       (when @show-why?
                         [:td.dj-from "← "
                          (clojure.string/join
                            " + "
                            (for [code (:provenance line)]
                              (format-provenance-code code (get (:assertions line) (keyword code)))))])]
                      ;; A line the assertions do not price says so on
                      ;; the face of the entry, not in a tooltip. The
                      ;; cost of goods sold is the case that matters:
                      ;; the student has to go to the record and say
                      ;; which goods went out, and they cannot be asked
                      ;; to hover over an em dash to find that out.
                      (when (and (:unresolved? line)
                                 ;; ...unless the costing panel directly
                                 ;; above is already saying it, or an
                                 ;; earlier line of this entry already
                                 ;; carries the same question: the two
                                 ;; cost lines wait on one answer.
                                 (not (and costing (:needs-lot? line)))
                                 (not (and (:needs-lot? line)
                                           (some :needs-lot? (take i lines)))))
                        [:tr.dj-needs
                         [:td]
                         [:td.dj-needs-cell {:colSpan 3}
                          [:span.dj-needs-mark "?"]
                          [:span.dj-needs-text
                           ;; Before submission the derivation's own reason
                           ;; -- "name the batch" -- asks for something the
                           ;; sentence builder does not offer: costing is the
                           ;; second act, opened by a correct revenue
                           ;; sentence. Say what comes next instead.
                           (cond
                             (and provisional? (:needs-lot? line))
                             "Not priced yet. Once the sale is submitted and the revenue recognized, you will name which batch these goods came out of, and the cost follows from the record."
                             (:needs-lot? line)
                             "Not priced yet: name the batch these goods came out of, under your sentence, and both cost lines fill in from what the record says they cost."
                             :else
                             (:unresolved-reason line))]]])
                      ;; The figure came from a calculation and is not the
                      ;; figure that calculation comes to. Said on the face
                      ;; of the entry, like an unpriced line: it is the
                      ;; student's own method disagreeing with their own
                      ;; number, and no hint is needed beyond saying so.
                      (when (false? (:ok? (:check line)))
                        [:tr.dj-needs.dj-mismatch
                         [:td]
                         [:td.dj-needs-cell {:colSpan 3}
                          [:span.dj-needs-mark "≠"]
                          [:span.dj-needs-text
                           (str "This is not what that calculation comes to. "
                                (case (get-in line [:check :basis])
                                  "time-based" "This period's share of that prepayment comes to "
                                  "systematic-allocation" "This period's share of that asset's life comes to "
                                  "estimation" "The confidences on the record give "
                                  "aging" "The rates you set against the age classes give "
                                  "percent-of-sales" "Those sales at that rate give "
                                  "The method you named gives ")
                                (format-currency (get-in line [:check :expected]))
                                ". Recompute, or say which method you are using.")]]])
                      (when open?
                        [:tr.dj-rule
                         [:td {:colSpan 4}
                          [:div.dj-rule-text [process-inline (str (:rule-text line))]]
                          ;; Drill-down: underneath a journal-entry line
                          ;; there are assertions and nothing else. This
                          ;; is the record; the line above is a reading
                          ;; of it.
                          (when-let [as (seq (:assertions line))]
                            [:div.dj-assertions
                             [:h6 "Underneath this line"]
                             (doall
                               (for [[code params] as]
                                 ^{:key (str "dja-" i "-" code)}
                                 [:div.dj-assertion
                                  [:code.dj-assertion-code (name code)]
                                  (when (seq params)
                                    [:span.dj-assertion-params
                                     ;; A flow assertion may hold several flows
                                     ;; (consumes shirts AND ink): a vector of
                                     ;; maps, each rendered on its own.
                                     (let [kv (fn [m] (clojure.string/join ", " (map (fn [[k v]] (str (name k) " " v)) m)))]
                                       (if (sequential? params)
                                         (clojure.string/join "; " (map kv params))
                                         (kv params)))])]))])
                          ;; Why this account, when the reason was given
                          ;; in an earlier event. Without this the
                          ;; drill-down stops at the edge of the event and
                          ;; the student cannot see what actually decided
                          ;; the account.
                          (when-let [es (seq (:established-by line))]
                            [:div.dj-established
                             [:h6 "Decided earlier"]
                             (doall
                               (for [[ei e] (map-indexed vector es)]
                                 ^{:key (str "dje-" i "-" ei)}
                                 [:div.dj-established-row
                                  (when (:date e) [:span.dj-established-date (:date e)])
                                  ;; The event's name, so it can be found in the chain.
                                  (when (:id e) [:span.dj-established-id (str "[" (:id e) "]")])
                                  [:span.dj-established-text
                                   (let [a (:assertions e)]
                                     (cond
                                       (:batch e)
                                       (str "batch " (:batch e) ": "
                                            (let [made (or (:creates a) (:receives a))
                                                  m (if (sequential? made) (first made) made)]
                                              (str (:quantity m) " " (:physical-item m)))
                                            (when (:unit-cost e) (str " at " (format-currency (:unit-cost e)) " each"))
                                            (when-let [c (:consumes a)]
                                              (str ", made from "
                                                   (clojure.string/join " and "
                                                     (for [f (if (sequential? c) c [c])]
                                                       (str (:quantity f) " " (:physical-item f)))))))
                                       :else
                                     (if-let [al (:allows a)]
                                       (str "you said this turns "
                                            (clojure.string/join " and "
                                              (or (seq (:consumes-items al))
                                                  (some-> (:consumes-item al) vector)))
                                            " into " (:creates-item al))
                                       (str "recorded as " (clojure.string/join ", "
                                                             (map name (keys a)))))))]]))])
                          ;; The reason is on the face of the entry now
                          ;; (dj-needs), so it is not repeated here.
                          ]])])))
               (doall
                 (for [[i p] (map-indexed vector placeholders)]
                   ^{:key (str "dj-ph-" i)}
                   [:tr.dj-line.dj-placeholder
                    [:td.dj-drcr (if (= "debit" (:side p)) "DR" "CR")]
                    [:td.dj-account "???"]
                    [:td.dj-amount "?"]
                    [:td.dj-prompt (:prompt p)]]))]])

           (when (seq lines)
             (let [{:keys [debits credits balanced?]} totals]
               [:p.dj-balance {:class (if balanced? "balanced" "unbalanced")}
                (if balanced?
                  "✓ Balanced"
                  (str "Debits " (format-currency debits)
                       " vs credits " (format-currency credits)
                       " -- not balanced yet"))]))

           (when (and @show-why? (seq context))
             [:p.dj-context
              "Context: "
              (clojure.string/join "; "
                (map #(str (:code %) " " (:role %)) context))])

           (when (seq not-reflected)
             [:div.dj-not-reflected
              ;; Not "not on the entry": `requires` is how a receivable or
              ;; a prepaid gets there at all, and `expects` is what lets
              ;; either be recognized. What these share is that none of
              ;; them is a line.
              [:h5 "Recorded here, but not as a line"]
              (doall
                (for [nr not-reflected]
                  ^{:key (:code nr)}
                  [:div.dj-nr-item
                   [:span.dj-nr-chip (:code nr)]
                   [:span.dj-nr-text [process-inline (str (:text nr))]]]))])])))))

(defn costing-step
  "The second act of a sale: cost the goods that went out.

   Recognizing revenue is what raises the question -- GAAP requires the
   merchandise to be costed at the point of sale -- and the record is the
   only thing that can answer it. So the student asserts nothing here.
   They go to the chain and identify the lot: the right goods, and enough
   of them. Naming it prices both cost lines, from what the record says
   those units cost, and the entry completes.

   Any lot that holds the goods, with enough of them, is a fair answer:
   which shirts were sold is the business's decision, and the cost of the
   sale follows from it. Once a lot is named the step says what the other
   lots would have cost, so that the choice is seen to matter.

   Wrong picks are free. This is a query, and a query you got wrong is
   answered by looking again, not by losing the problem."
  []
  (let [d        (state/derived-je)
        needed   (first (filter :needs-lot? (:lines d)))
        holdings (:holdings d)
        provided (:provides (state/selected-assertions))
        picked   (:from-event provided)
        ;; Names, not keywords: the holdings come back from JSON with
        ;; string values, and the selection's item is a string too.
        item     (client-flow-item provided)
        qty      (some-> (:quantity provided) js/parseFloat)
        choose!  (fn [id]
                   (state/update-assertion-parameter! :provides :from-event id)
                   (api/derive-je!))
        ;; The lots that could have answered: same goods, enough of them.
        fits     (when (and item qty)
                   (filter #(and (= item (some-> (:item %) name)) (>= (:left %) qty) (:unit-cost %)) holdings))
        chosen   (first (filter #(= (:id %) picked) fits))
        others   (remove #(= (:id %) picked) fits)]
    (cond
      needed
      [:div.costing-step
       [:div.costing-header
        [:h4 "Now cost what went out"]
        [:p.costing-why
         "You have recognized the revenue. The goods that earned it had a cost, and "
         "that cost belongs against this sale. Which cost depends on which goods went "
         "out, and that is the business's to say: "
         [:strong "any batch below that holds these goods, with enough left, is a fair answer."]
         " The cost of goods sold follows from the one you name."]]
       (if (seq holdings)
         [:table.costing-lots
          [:thead [:tr [:th ""] [:th "Batch"] [:th "Date"] [:th "What it holds"] [:th "Left"] [:th "Each"]]]
          [:tbody
           (doall
             (for [h holdings]
               ^{:key (:id h)}
               [:tr.costing-lot
                {:class (when (= (:id h) picked) "picked")
                 ;; The row is a big target for the radio it holds; a
                 ;; click on the input itself is handled once, by the
                 ;; input, so the entry is not derived twice.
                 :on-click (fn [e]
                             (when-not (= "INPUT" (.. e -target -tagName))
                               (choose! (:id h))))}
                [:td.costing-radio
                 [:input {:type "radio"
                          :id (str "lot-" (:id h))
                          :name "costing-lot"
                          :value (:id h)
                          :checked (= (:id h) picked)
                          :aria-label (str "Batch " (:id h))
                          :on-change #(choose! (:id h))}]]
                [:td.costing-id [:label {:for (str "lot-" (:id h))} (:id h)]]
                [:td (:date h)]
                [:td (name (:item h))]
                [:td.costing-num (:left h)]
                [:td.costing-num (when (:unit-cost h) (format-currency (:unit-cost h)))]]))]]
         [:p.costing-empty "This business's record holds no goods to cost this against."])
       ;; The refusal, in the student's own terms. It is the derivation
       ;; talking -- the same text the entry shows -- so there is one
       ;; account of what is wrong, not two.
       (when picked
         [:p.costing-verdict (:unresolved-reason needed)])]

      ;; Resolved: say what the choice did, and what another would have.
      chosen
      [:div.costing-step.costing-done
       [:p.costing-chosen
        (str "Costed from " (:id chosen) ": " qty " at " (format-currency (:unit-cost chosen))
             " each is " (format-currency (* qty (:unit-cost chosen))) ".")
        (when (seq others)
          (str " From "
               (str/join ", or " (map #(str (:id %) " it would have been "
                                           (format-currency (* qty (:unit-cost %))))
                                      others))
               ". Same sale, same revenue; the cost is whichever shirts the business says it sold."))]]

      :else nil)))

(defn drill-stuck-nudge
  "Stuck detection: after consecutive misses, point at the tutorial
   section that teaches the assertion the student keeps omitting."
  []
  (let [{:keys [level miss-streak miss-assertions]} (state/drill-state)]
    (when (and miss-streak (>= miss-streak 2))
      (let [[assertion _] (first (sort-by (comp - val) miss-assertions))
            target (tutorials/stuck-section level assertion)]
        [:div.drill-stuck-nudge
         [:p (if assertion
               (str "That's " miss-streak " in a row — and it keeps coming down to "
                    (name assertion) ". Mistakes here are free; a quick re-read might help.")
               (str "That's " miss-streak " in a row. Mistakes here are free; a quick re-read might help."))]
         [:button.secondary
          {:on-click #(do (api/start-section-clock!)
                          (state/start-tutorial-quiz! level
                                                      :review-only? true
                                                      :section (:index target 0)))}
          (if target
            (str "Review: " (:heading target))
            "Review the tutorial")]]))))

(defn drill-next-controls
  "Round-aware next controls for the tutorial practice drill. Passing a
   round — by ratio (pass-count of round-size, reachable early) or by
   streak (streak-pass consecutive correct) — completes the tutorial and
   unlocks Year 1 recording. A dead round (neither bar still reachable)
   offers a fresh one; test-out entrants are routed to the tutorial
   reading instead, with the fresh round as the alternative."
  []
  (let [{:keys [attempted correct level round-size pass-count
                streak streak-pass entry-path]} (state/drill-state)
        ;; A pattern missed is owed until it is got right (c7: a learner
        ;; missed the credit sale once and passed by a streak of other
        ;; patterns; the miss was never retested). The round can run past
        ;; its size to collect what is owed.
        owed (state/drill-owed)
        remaining (max 0 (- round-size attempted))
        streak-passed? (and streak-pass (>= streak streak-pass))
        score-passed? (or (>= correct pass-count) streak-passed?)
        passed? (and score-passed? (not owed))
        streak-reachable? (and streak-pass (>= (+ streak remaining) streak-pass))
        unreachable? (and (not score-passed?)
                          (< (+ correct remaining) pass-count)
                          (not streak-reachable?))]
    (cond
      (and passed? (state/lessons-mode?) (tutorials/capstone-lesson? level))
      [:button.primary.drill-pass-btn
       {:on-click #(do (state/end-drill!)
                       (api/save-drill-state! nil)
                       (state/clear-feedback!)
                       (state/set-current-problem! nil)
                       (api/start-capstone-round! level))}
       "Round passed — now your own year →"]

      ;; Half of a pair: straight on to the next lesson's page, and the
      ;; check-in comes at the end of that one.
      (and passed? (state/lessons-mode?) (tutorials/continues? level))
      [:button.primary.drill-pass-btn
       {:on-click #(do (api/complete-tutorial! level)
                       (state/end-drill!)
                       (api/save-drill-state! nil)
                       (state/clear-feedback!)
                       (state/set-current-problem! nil)
                       (api/enter-lessons!))}
       (str "Round passed — on to " (some-> (tutorials/lesson-after level) lesson-title) " →")]

      (and passed? (state/lessons-mode?))
      [:button.primary.drill-pass-btn
       {:on-click #(let [round (state/drill-state)]
                     (api/complete-tutorial! level)
                     (state/end-drill!)
                     (api/save-drill-state! nil)
                     (state/clear-feedback!)
                     (state/set-current-problem! nil)
                     (state/start-checkin! level round)
                     (api/fetch-lesson-summary! level))}
       (if (and streak-passed? (< correct pass-count))
         (str streak-pass " in a row — lesson complete →")
         "Lesson complete →")]

      passed?
      [:button.primary.drill-pass-btn
       {:on-click #(do
                     (api/complete-tutorial! level)
                     (state/end-drill!)
                     (api/save-drill-state! nil)
                     (state/clear-feedback!)
                     (state/set-current-problem! nil)
                     (api/fetch-guided-state!))}
       (if (and streak-passed? (< correct pass-count))
         (str streak-pass " in a row — start recording Year 1 →")
         "You're ready — start recording Year 1 →")]

      unreachable?
      (if (= entry-path :test-out)
        [:div.drill-testout-fail
         [:button.primary.drill-retry-btn
          {:on-click #(do
                        (state/end-drill!)
                     (api/save-drill-state! nil)
                        (state/clear-feedback!)
                        (state/set-current-problem! nil)
                        (api/start-section-clock!)
                        (state/start-tutorial-quiz! level))}
          (str "Not quite (" correct " of " attempted ") — read the tutorial")]
         [:button.secondary
          {:on-click #(do
                        (state/reset-drill-round!)
                        (state/clear-feedback!)
                        (api/fetch-problem! (state/current-level)))}
          "Try another round instead"]]
        [:button.primary.drill-retry-btn
         {:on-click #(do
                       (state/reset-drill-round!)
                       (state/clear-feedback!)
                       (api/fetch-problem! (state/current-level)))}
         (str "Not quite (" correct " of " attempted ") — try a fresh round")])

      :else
      [:<>
       [:button.primary
        {:on-click #(do
                      (state/clear-feedback!)
                      (api/fetch-problem! (state/current-level)))}
        (if (and score-passed? owed)
          (str "Nearly — " (if (= 1 (count owed)) "one pattern" (str (count owed) " patterns"))
               " you missed still to get right →")
          "Next Practice Problem")]
       ;; The bar has been cleared; what is left is a recommendation, not
       ;; a gate. Retesting a missed pattern is there because a c7
       ;; learner passed on a streak and was never asked the pattern they
       ;; got wrong -- worth nudging, not worth trapping someone who has
       ;; already met the standard the round sets.
       (when (and score-passed? owed)
         [:button.secondary.drill-skip-btn
          {:on-click #(do
                        (api/complete-tutorial! level)
                        (state/end-drill!)
                     (api/save-drill-state! nil)
                        (state/clear-feedback!)
                        (state/set-current-problem! nil)
                        (api/fetch-guided-state!))}
          "Start recording Year 1 anyway →"])])))

(defn worked-example-panel
  "The ALEKS Explanation semantics, adapted: the sentence builder now
   holds the canonical assertions, and this panel shows the JE they
   derive. The problem is forfeited — the only way forward is a fresh
   one, at no cost to the round."
  []
  [:div.worked-example
   [:div.worked-example-banner
    [:h3 "Worked example"]
    [:p "The sentence builder now shows the full set of assertions for this transaction, and below is the journal entry they produce — click a line to see the rule behind it. This problem won't count toward your round, and neither does looking."]]
   [derived-je-panel]
   [:div.actions
    [:button.primary
     {:on-click #(do
                   (state/set-drill-worked-example! false)
                   (state/clear-selections!)
                   (state/toggle-assertion! :has-date)
                   (state/clear-feedback!)
                   (api/fetch-problem! (state/current-level)))}
     "Try a fresh problem"]]])

(defn- retention-next-controls
  "Between look-back problems, and out of the last one. Right or wrong,
   the student moves on: this check informs, it does not gate."
  []
  (let [{:keys [level results]} (state/checkin)]
    (if (< (count results) state/retention-size)
      [:button.primary
       {:on-click #(do (state/clear-feedback!)
                       (api/fetch-retention-problem! level))}
       "Next →"]
      [:button.primary
       {:on-click #(do (state/clear-feedback!)
                       (state/set-current-problem! nil)
                       (state/set-checkin-phase! :results))}
       "See how it went →"])))

(defn feedback-panel []
  (let [feedback (state/feedback)
        selected (state/selected-assertions)
        problem (state/current-problem)
        is-reverse? (= (:problem-type problem) "reverse")
        is-construct? (= (:problem-type problem) "construct")
        worked-example? (and (state/drill-active?)
                             (state/drill-worked-example?))
        je (state/get-constructed-je)]
    [:div.column.feedback-panel
     [:h2 "Feedback"]

     ;; Show JE constructor for construct mode (disabled after submission)
     (when is-construct?
       [je-constructor problem :disabled? (some? feedback)])

     ;; Worked example (drill only): canonical assertions + derived JE,
     ;; problem forfeited
     (when worked-example?
       [worked-example-panel])

     ;; Show Submit/Clear/Cancel buttons before feedback is received
     (when (and (nil? feedback) (not worked-example?))
       [:div.actions
        (if is-construct?
          ;; For construct mode: submit JE
          [:button.primary
           {:on-click #(api/submit-je!)
            :disabled (or (nil? (:debit-account je))
                         (nil? (:credit-account je))
                         (nil? (:amount je)))}
           "Submit Journal Entry"]
          ;; For assertion modes: submit assertions
          ;; Use simulation-specific submit when in simulation mode
          [:button.primary
           {:on-click #(cond
                         ;; Drill problems are unledgered practice — full
                         ;; feedback path, even inside the guided arc
                         (state/drill-active?) (api/submit-answer!)
                         (state/guided-mode?) (api/submit-guided-answer!)
                         (state/simulation-mode?) (api/submit-simulation-answer!)
                         :else (api/submit-answer!))
            :disabled (empty? (keys selected))}
           (if (and (state/guided-mode?) (not (state/drill-active?)))
             "Record Transaction"
             "Submit Answer")])
        [:button.secondary
         {:on-click #(if is-construct?
                      (state/clear-je-fields!)
                      (do (state/clear-selections!)
                          (state/toggle-assertion! :has-date)
                          (when-let [date (get-in problem [:variables :date])]
                            (state/update-assertion-parameter! :has-date :date date))))}
         "Clear"]
        ;; ALEKS-style explanation, drill only: see the worked recording
        ;; at the cost of this problem not counting toward the round
        ;; "What would this produce?" was here. The entry produces itself
        ;; now, continuously, so there is nothing left to ask for.
        (when (and (state/drill-active?) (not is-construct?))
          [:button.secondary.worked-example-btn
           {:on-click #(api/show-worked-example!)}
           "Show me a worked example"])
        ;; Cancel button only in simulation mode
        (when (state/simulation-mode?)
          [:button.cancel-btn
           {:on-click #(api/cancel-transaction!)}
           "Cancel Transaction"])])

     (cond
       ;; Show current selection status
       (and (nil? feedback) (not worked-example?) (seq selected))
       [:div.status
        [:p "Assertions selected: " (count (keys selected))]
        ;; Live, and provisional. The entry redraws as the sentence is
        ;; built; the heading says "so far" until it is submitted, so a
        ;; balanced-looking entry is not mistaken for a correct answer.
        ;; (An entry CAN balance with a line that has no amount -- see
        ;; the credit sale with its `requires` removed.)
        [derived-je-panel {:provisional? true}]]

       ;; Show feedback after submission
       (some? feedback)
       [:div.feedback
        [:div.status {:class (name (:status feedback))}
         ;; The status arrives from JSON as a string.
         [:h3 (case (keyword (:status feedback))
                :correct "✓ Correct!"
                :incorrect "✗ Incorrect"
                :incomplete "⚠ Incomplete"
                :indeterminate "Cannot classify"
                (str "Status: " (:status feedback)))]]

        ;; The outcome and the way on, together and first: the entry
        ;; below can run long, and the exit should not be under it.
        (when (state/drill-active?)
          [drill-stuck-nudge])

        ;; A sale whose cost is not yet matched is not a finished
        ;; entry, so there is nowhere to go on to. Holding the advance
        ;; here rather than disabling a button keeps the reason visible:
        ;; the work left is up in the costing step.
        (if (and (= :correct (keyword (:status feedback)))
                 (some :needs-lot? (:lines (state/derived-je))))
          [:p.actions-blocked
           "This entry is not finished: name the batch the goods came out of, under your sentence."]
          [:div.actions
           (cond
             (state/drill-active?)
             [drill-next-controls]
             (state/retention-active?)
             [retention-next-controls]
             :else
             [:button.primary
              {:on-click #(do
                            (api/fetch-problem! (state/current-level))
                            (state/clear-feedback!)
                            (when is-construct? (state/clear-je-fields!)))}
              "Next Problem"])])

        ;; After a miss, the correct entry -- once, priced. The student's
        ;; own entry is not drawn here: the derived panel below is the
        ;; authority on it and carries the rule behind each line. This
        ;; block used to draw it a second time, and withheld the correct
        ;; entry whenever its accounts matched the student's, so a
        ;; student with the accounts right and the assertions wrong saw
        ;; their own entry twice and the answer never.
        (when-not is-reverse?
          (let [classification (:classification feedback)
                missed? (not= :correct (keyword (:status feedback)))
                ;; Derived by the grader from the canonical assertions;
                ;; where it could not, the classification's accounts alone.
                correct-lines (or (seq (:correct-lines feedback))
                                  (for [e (get-in feedback [:correct-classification :journal-entry])
                                        [side account] [["debit" (:debit e)] ["credit" (:credit e)]]]
                                    {:side side :account account :amount (:amount e)}))
                line-key (juxt #(name (:side %)) :account :amount)
                same-entry? (and (seq (:derived-lines feedback))
                                 (= (set (map line-key (:derived-lines feedback)))
                                    (set (map line-key correct-lines))))]
            [:div.je-comparison
             (when (and missed? (seq correct-lines))
               [:div.journal-entry.correct-je
                [:h4 "The correct entry:"]
                [:table.dj-table
                 [:tbody
                  (for [[i line] (map-indexed vector correct-lines)]
                    ^{:key (str "correct-" i)}
                    [:tr.dj-line {:class (name (:side line))}
                     [:td.dj-drcr (if (= "debit" (name (:side line))) "DR" "CR")]
                     [:td.dj-account {:class (name (:side line))} (:account line)
                      (when-let [it (repeated-account-item line correct-lines)]
                        [:span.dj-item (str " — " it)])]
                     [:td.dj-amount (if-let [a (:amount line)] (format-currency a) "—")]])]]
                ;; Two classifications can post identically -- a contract
                ;; sale and a credit sale, which is the point of Level 4 --
                ;; and then the fault is upstream of the entry.
                (when same-entry?
                  ;; Most often a transaction GAAP says less about than
                  ;; happened -- a design made in-house. The entry is
                  ;; right; what is missing is the rest of the record.
                  [:p.je-same-accounts
                   "Your assertions already produce the correct entry, so what is missing does not change it. It records what happened that the entry leaves out — and the record needs it all the same."])])
             ;; The note explains the entry above it: after a miss that
             ;; is the correct one, and the student's nearest match's note
             ;; (depreciation, say, under a service purchase) misled.
             (when-let [note (:note (if missed? (:correct-classification feedback) classification))]
               [:p.note [process-inline note]])]))

        ;; For reverse problems, show the transaction narrative after submission
        (when (and is-reverse? (:narrative problem))
          [:div.narrative-reveal
           [:h4 "Transaction:"]
           (narrative-paragraphs (:narrative problem))])

        ;; Hints come after the JE comparison
        (when-let [hints (:hints feedback)]
          (when (seq hints)
            [:div.hints
             [:h4 "Why was this wrong?"]
             [:ul
              (for [hint hints]
                ^{:key hint}
                [:li [process-inline (str hint)]])]]))

        ;; Dual fluency: the entry derived from the student's own
        ;; assertions, rule by rule. A correct sale's cost lines stay
        ;; unpriced here until the costing step, under the sentence, is
        ;; answered; then the entry settles into one priced block.
        [derived-je-panel]

]

       :else
       [:div.instructions
        [:p "Read the transaction and select the relevant assertions."]
        [:p "The assertions describe the properties of the transaction."]
        [:p "When you're ready, click 'Submit Answer'."]])]))

(defn app-content []
  (let [problem (state/current-problem)
        is-construct? (= (:problem-type problem) "construct")]
    [:div.app-container
     [:header
      [:div.header-left
       [:h1 "Assertive Accounting Learning Platform"]]
      [user-header]]
     [:div {:class (if is-construct? "two-column-layout" "three-column-layout")}
      [narrative-panel]
      (when-not is-construct?
        [assertion-panel])
      [feedback-panel]]]))

;; ==================== Business Simulation Components ====================

(defn format-currency
  "Format a number as currency."
  [amount]
  (if amount
    (str "$" (.toLocaleString (js/Math.abs amount) "en-US" #js {:minimumFractionDigits 2 :maximumFractionDigits 2}))
    "$0.00"))

(defn business-dashboard
  "Shows current business state metrics."
  []
  (let [bstate (state/business-state)]
    (when bstate
      [:div.business-dashboard
       [:h3 "Your Business Status"]
       [:div.metrics-grid
        [:div.metric
         [:span.metric-label "Cash"]
         [:span.metric-value (format-currency (:cash bstate))]]
        [:div.metric
         [:span.metric-label "Blank T-Shirts"]
         [:span.metric-value (str (get-in bstate [:inventory :blank-tshirts] 0) " units")]]
        [:div.metric
         [:span.metric-label "Ink Cartridges"]
         [:span.metric-value (str (get-in bstate [:inventory :ink-cartridges] 0) " units")]]
        [:div.metric
         [:span.metric-label "Finished Goods"]
         [:span.metric-value (str (:finished-goods bstate 0) " printed shirts")]]
        (when (seq (:accounts-payable bstate))
          [:div.metric
           [:span.metric-label "Accounts Payable"]
           [:span.metric-value
            (format-currency (reduce + 0 (vals (:accounts-payable bstate))))]])
        (when (seq (:accounts-receivable bstate))
          [:div.metric
           [:span.metric-label "Accounts Receivable"]
           [:span.metric-value
            (format-currency (reduce + 0 (vals (:accounts-receivable bstate))))]])
        (when (seq (:equipment bstate))
          [:div.metric
           [:span.metric-label "Equipment"]
           [:span.metric-value
            (str/join ", " (map name (:equipment bstate)))]])]
       [:div.period-info
        [:span (str "Period " (:current-period bstate 1))]
        [:span.moves (str "Moves: " (:moves-remaining bstate 5) " remaining")]
        [:span.sim-date (str "Date: " (:simulation-date bstate))]]])))

;; Actions that require student parameter selection
(def actions-requiring-params
  "These actions need student input before starting."
  #{:purchase-inventory-cash :purchase-inventory-credit})

(defn action-button
  "Renders a single action button.
   Actions in actions-requiring-params are staged for parameter entry;
   others start directly."
  [{:keys [key label description level available reason]}]
  [:button.action-btn
   {:class (when-not available "disabled")
    :disabled (not available)
    :title (if available description reason)
    :on-click #(when available
                 (if (contains? actions-requiring-params key)
                   (state/set-staged-action! key)
                   (api/start-simulation-action! key)))}
   [:span.action-label label]
   [:span.action-level (str "L" level)]
   (when-not available
     [:span.action-reason reason])])

;; Parameter definitions for each action type
(def action-parameters
  "Defines the parameters students can enter for each action type."
  {:purchase-inventory-cash
   [{:key :inventory-type :label "Item Type" :type :select
     :options [["blank-tshirts" "Blank T-Shirts ($5/unit)"]
               ["ink-cartridges" "Ink Cartridges ($25/unit)"]]}
    {:key :quantity :label "Quantity" :type :number :min 1}
    {:key :vendor :label "Vendor" :type :select
     :options ["PrintSupplyCo" "TextileDirect" "InkMasters" "GarmentWholesale"]}]

   :purchase-inventory-credit
   [{:key :inventory-type :label "Item Type" :type :select
     :options [["blank-tshirts" "Blank T-Shirts ($5/unit)"]
               ["ink-cartridges" "Ink Cartridges ($25/unit)"]]}
    {:key :quantity :label "Quantity" :type :number :min 1}
    {:key :vendor :label "Vendor" :type :select
     :options ["PrintSupplyCo" "TextileDirect" "InkMasters" "GarmentWholesale"]}]

   :sell-tshirts-cash
   [{:key :quantity :label "Quantity" :type :number :min 1 :max-fn :finished-goods}
    {:key :customer :label "Customer" :type :select
     :options ["LocalSportsTeam" "CampusBoutique" "EventPlannersCo" "RetailPartner"]}]

   :sell-tshirts-credit
   [{:key :quantity :label "Quantity" :type :number :min 1 :max-fn :finished-goods}
    {:key :customer :label "Customer" :type :select
     :options ["LocalSportsTeam" "CampusBoutique" "EventPlannersCo" "RetailPartner"]}]})

(defn param-input
  "Render a single parameter input field.
   Options can be in multiple formats:
   - Maps: [{:value 'v1' :label 'Label 1'} ...]
   - Tuples: [['value1' 'Label 1'] ...]
   - Strings: ['Option1' 'Option2']"
  [param-def business-state]
  (let [k (:key param-def)
        current-val (get (state/staged-params) k)
        max-val (when-let [max-fn (:max-fn param-def)]
                  (get business-state max-fn))]
    [:div.param-field
     [:label (:label param-def)]
     (case (:type param-def)
       :number
       [:input {:type "number"
                :min (:min param-def 0)
                :max (or max-val 999999)
                :value (or current-val "")
                :placeholder (str (:label param-def)
                                 (when max-val (str " (max: " max-val ")")))
                :on-change #(state/update-staged-param! k (js/parseInt (.. % -target -value)))}]

       :select
       [:select {:value (or current-val "")
                 :on-change #(state/update-staged-param! k (.. % -target -value))}
        [:option {:value ""} (str "Select " (:label param-def))]
        (for [opt (:options param-def)]
          ;; Handle map {:value :label}, tuple [value label], or string formats
          (let [[value label] (cond
                                (map? opt) [(:value opt) (:label opt)]
                                (vector? opt) opt
                                :else [opt opt])]
            ^{:key value}
            [:option {:value value} label]))])]))

(defn action-param-form
  "Form for entering parameters for a staged action."
  []
  (let [staged (state/staged-action)
        params (state/staged-params)
        business-state (state/business-state)
        ;; Use dynamic schemas from backend, fallback to hardcoded for compatibility
        schemas (state/action-schemas)
        param-defs (or (get-in schemas [staged :parameters])
                       (get action-parameters staged []))
        action-info (first (filter #(= (:key %) staged) (state/simulation-available-actions)))]
    (when staged
      [:div.param-form
       [:h4 (str "Configure: " (:label action-info (:name staged)))]
       [:div.param-fields
        (for [param-def param-defs]
          ^{:key (:key param-def)}
          [param-input param-def business-state])]
       [:div.param-actions
        [:button.start-tx-btn
         {:on-click #(api/start-simulation-action! staged params)}
         "Start Transaction"]
        [:button.cancel-btn
         {:on-click #(state/clear-staged-action!)}
         "Cancel"]]])))

(defn action-selection-panel
  "Panel for selecting actions in simulation mode.
   Filters actions based on the current tutorial stage."
  []
  (let [all-actions (state/simulation-available-actions)
        pending (state/pending-transaction)
        staged (state/staged-action)
        current-stage (state/current-stage)
        unlocked-action-keys (tutorials/get-unlocked-actions current-stage)
        ;; Filter actions to only show those unlocked at current stage
        actions (filter #(contains? unlocked-action-keys (keyword (:key %))) all-actions)
        ;; Check if there are locked actions the student can't access yet
        locked-count (- (count all-actions) (count actions))]
    [:div.action-panel
     [:h3 "What do you want to do?"]
     (cond
       ;; Has pending transaction - show info only
       pending
       [:div.pending-alert
        [:p.pending-message "Complete the current transaction to continue."]
        [:span.pending-attempts (str "Attempts: " (:attempts pending 0))]]

       ;; Has staged action - show parameter form
       staged
       [action-param-form]

       ;; Show action buttons
       (seq actions)
       [:div.action-buttons
        (for [action actions]
          ^{:key (:key action)}
          [action-button action])
        ;; Show hint about locked actions
        (when (pos? locked-count)
          [:div.locked-actions-hint
           [:p (str locked-count " more action" (when (> locked-count 1) "s")
                    " available at higher stages")]])]

       ;; No actions available
       :else
       [:div.no-actions
        [:p "No actions available yet."]
        [:p.hint "Complete the tutorial to unlock actions."]
        [:button.refresh-btn
         {:on-click #(api/fetch-simulation-state!)}
         "Refresh"]])]))

(defn ledger-entry-row
  "Renders a single ledger entry."
  [entry]
  (let [je (:journal-entry entry)]
    [:tr.ledger-row
     [:td.ledger-date (:date entry)]
     [:td.ledger-desc (subs (:narrative entry) 0 (min 60 (count (:narrative entry))))
      (when (> (count (:narrative entry)) 60) "...")]
     [:td.ledger-debit (:debit je) " " (je-amount-str (:amount je))]
     [:td.ledger-credit (:credit je) " " (je-amount-str (:amount je))]
     [:td.ledger-amount (format-currency (:amount (:variables entry)))]]))

(defn ledger-view
  "Shows the user's transaction ledger."
  []
  (let [entries (state/ledger)]
    [:div.ledger-view
     [:h3 "SP's Transaction Ledger"]
     (if (seq entries)
       [:table.ledger-table
        [:thead
         [:tr
          [:th "Date"]
          [:th "Description"]
          [:th "Debit"]
          [:th "Credit"]
          [:th "Amount"]]]
        [:tbody
         (for [entry entries]
           ^{:key (str (:id entry))}
           [ledger-entry-row entry])]]
       [:p.empty-ledger "No transactions recorded yet. Start by selecting an action above!"])]))

;; Action type labels for display
(def action-labels
  {:purchase-inventory-cash "Purchasing Inventory (Cash)"
   :purchase-inventory-credit "Purchasing Inventory (on Credit)"
   :purchase-equipment-cash "Purchasing Equipment (Cash)"
   :purchase-equipment-credit "Purchasing Equipment (on Credit)"
   :sell-tshirts-cash "Selling T-Shirts (Cash)"
   :sell-tshirts-credit "Selling T-Shirts (on Credit)"
   :produce-tshirts "Producing T-Shirts"
   :pay-vendor "Paying Vendor"
   :collect-receivable "Collecting from Customer"})

(def inventory-type-labels
  "Human-readable labels for inventory types (raw materials)."
  {"blank-tshirts" "Blank T-Shirts (Raw Materials)"
   "ink-cartridges" "Ink Cartridges (Raw Materials)"
   :blank-tshirts "Blank T-Shirts (Raw Materials)"
   :ink-cartridges "Ink Cartridges (Raw Materials)"})

(defn transaction-summary-panel
  "Shows structured transaction details instead of narrative prose."
  []
  (let [pending (state/pending-transaction)
        vars (:variables pending)]
    [:div.column.transaction-panel
     [:h2 "Your Transaction"]
     (when pending
       [:div.transaction-summary
        [:div.transaction-type
         [:strong (get action-labels (:action-type pending) "Transaction")]]
        [:div.transaction-date
         [:span.label "Date: "] [:span.value (:date vars)]]

        ;; Show relevant details based on transaction type
        (when-let [equip (:equipment-type vars)]
          [:div.transaction-detail
           [:span.label "Equipment: "] [:span.value equip]])

        ;; Show inventory type (new)
        (when-let [inv-type (:inventory-type vars)]
          [:div.transaction-detail
           [:span.label "Item: "] [:span.value (get inventory-type-labels inv-type inv-type)]])

        (when-let [qty (:quantity vars)]
          [:div.transaction-detail
           [:span.label "Quantity: "] [:span.value qty " units"]])

        (when-let [qty (:quantity-consumed vars)]
          [:div.transaction-detail
           [:span.label "Materials Used: "] [:span.value qty " units"]])

        (when-let [vendor (:vendor vars)]
          [:div.transaction-detail
           [:span.label "Vendor: "] [:span.value vendor]])

        (when-let [customer (:customer vars)]
          [:div.transaction-detail
           [:span.label "Customer: "] [:span.value customer]])

        (when-let [amt (:amount vars)]
          [:div.transaction-amount
           [:span.label "Amount: "] [:span.value "$" amt]])])]))

;; ==================== Tutorial Components ====================

(defn- process-inline
  "Process **bold**, *italic* and `code` inline markup, returning hiccup
   elements. Uses re-seq with alternation: bold is matched first (greedy
   **), then italic (*), then code (`), then plain text. Backticks used to
   show as themselves (Matt, 2026-10-09)."
  [text]
  (if-not (re-find #"[*`]" text)
    text
    (let [tokens (re-seq #"\*\*([^*]+)\*\*|\*([^*`]+)\*|`([^`]+)`|([^*`]+|[*`])" text)]
      (into [:span]
            (map-indexed
             (fn [i [_ bold italic code plain]]
               (cond
                 ;; A bold or italic phrase may hold `code` of its own.
                 bold [:strong {:key i} (process-inline bold)]
                 italic [:em {:key i} (process-inline italic)]
                 code [:code.inline-code {:key i} code]
                 plain [:span {:key i} plain]))
             tokens)))))

(defn- assertion-lines
  "A block of `name: value` assertion lines.

   Shared by the tutorial body's ::assertions block and the
   orientation's worked example. The student is choosing between those
   two screens, so an assertion must look the same on both -- which it
   cannot if each one builds its own markup."
  [lines]
  [:div.assertion-block
   (for [[i line] (map-indexed vector lines)
         :when (not (str/blank? line))
         :let [m (re-find #"^([^:]+):\s*(.+)" line)]]
     ^{:key i}
     [:div.assertion-item
      [:span.assertion-name (str/trim (if m (nth m 1) line))]
      [:span.assertion-value [process-inline (str/trim (if m (nth m 2) ""))]]])])

(defn- journal-lines
  "A journal entry from `DR Account $100` / `CR Account $100` lines.
   Shared for the same reason as `assertion-lines`."
  [lines]
  [:div.journal-entry-block
   [:div.je-header "Journal Entry"]
   [:div.je-body
    (for [[i line] (map-indexed vector lines)
          :when (not (str/blank? line))
          :let [t (str/trim line)
                credit? (str/starts-with? t "CR")
                cleaned (str/replace t #"^(DR|CR)\s+" "")
                m (re-find #"^(.+?)\s+\$([ -~,\d]+)$" cleaned)]]
      ^{:key i}
      [:div.je-line {:class (if credit? "credit" "debit")}
       [:span.je-label (if credit? "CR" "DR")]
       [:span.je-account (str/trim (if m (nth m 1) cleaned))]
       (when m [:span.je-amount (str "$" (nth m 2))])])]])

(defn- render-markdown
  "Markdown-like rendering for tutorial content.
   Handles **bold**, *italic*, tables, lists, arrow conclusions,
   ::assertions blocks, and ::journal blocks."
  [text]
  (if (str/blank? text)
    [:span]
    (let [paragraphs (str/split text #"\n\n+")]
      [:div.markdown-content
       (for [[idx para] (map-indexed vector paragraphs)]
         ^{:key idx}
         (cond
           ;; Assertion block (::assertions ... ::)
           (str/starts-with? (str/trim para) "::assertions")
           (with-meta
             (assertion-lines (-> (str/trim para)
                                  (str/replace #"^::assertions\n?" "")
                                  (str/replace #"\n?::$" "")
                                  str/split-lines))
             {:key idx})

           ;; Journal entry block (::journal ... ::)
           (str/starts-with? (str/trim para) "::journal")
           (with-meta
             (journal-lines (-> (str/trim para)
                                (str/replace #"^::journal\n?" "")
                                (str/replace #"\n?::$" "")
                                str/split-lines))
             {:key idx})

           ;; Table detection (starts with |)
           (str/starts-with? (str/trim para) "|")
           (let [lines (str/split-lines para)
                 data-lines (remove #(re-matches #"\|[-|\s]+\|" %) lines)
                 rows (for [line data-lines]
                        (-> line
                            (str/replace #"^\||\|$" "")
                            (str/split #"\|")
                            (->> (map str/trim))))]
             [:table.tutorial-table {:key idx}
              [:thead
               [:tr
                (for [[cidx cell] (map-indexed vector (first rows))]
                  ^{:key cidx}
                  [:th [process-inline cell]])]]
              [:tbody
               (for [[ridx row] (map-indexed vector (rest rows))]
                 ^{:key ridx}
                 [:tr
                  (for [[cidx cell] (map-indexed vector row)]
                    ^{:key cidx}
                    [:td [process-inline cell]])])]])

           ;; Numbered list (starts with 1. 2. etc.)
           (re-find #"^\d+\.\s" (str/trim para))
           [:ol {:key idx}
            (for [[lidx item] (map-indexed vector (str/split-lines para))]
              ^{:key lidx}
              [:li [process-inline (str/replace item #"^\d+\.\s+" "")]])]

           ;; Bullet list (starts with - or *)
           (re-find #"^[\-\*]\s" (str/trim para))
           [:ul {:key idx}
            (for [[lidx item] (map-indexed vector (str/split-lines para))]
              ^{:key lidx}
              [:li [process-inline (str/replace item #"^[\-\*]\s+" "")]])]

           ;; A paragraph of several kinds of line -- a heading line,
           ;; bullets, an arrow conclusion -- rendered line by line. As one
           ;; arrow box it ran its lines together and was hard to read
           ;; (Matt, 2026-10-09).
           (and (str/includes? (str/trim para) "\n")
                (some #(re-find #"^\s*([\-\*]\s|→)" %) (str/split-lines para)))
           (let [lines  (remove str/blank? (str/split-lines para))
                 kind   #(cond (re-find #"^\s*[\-\*]\s" %) :bullet
                               (re-find #"^\s*→" %) :arrow
                               :else :text)
                 groups (partition-by kind lines)]
             [:div.md-block {:key idx}
              (for [[gidx g] (map-indexed vector groups)]
                ^{:key gidx}
                (case (kind (first g))
                  :bullet [:ul (for [[lidx item] (map-indexed vector g)]
                                 ^{:key lidx}
                                 [:li [process-inline (str/replace item #"^\s*[\-\*]\s+" "")]])]
                  :arrow  [:p.conclusion [process-inline (str/join " " g)]]
                  [:p [process-inline (str/join " " g)]]))])

           ;; Arrow notation (→)
           (str/includes? para "→")
           [:p.conclusion {:key idx} [process-inline para]]

           ;; Regular paragraph
           :else
           [:p {:key idx} [process-inline para]]))])))


;; ==================== Tutorial Quiz Flow Components ====================

(defn- grade-quiz
  "Grade quiz answers. Returns {:all-correct? :results :missed}
   results is a vector of {:question :correct? :user-answer :correct-answer :explanation}
   missed is a vector of the original question maps for retry."
  [questions answers]
  (let [results (mapv (fn [q]
                        (let [user-idx (get answers (:id q))
                              correct? (= user-idx (:correct q))]
                          {:question (:question q)
                           :correct? correct?
                           :user-answer (when user-idx (nth (:choices q) user-idx))
                           :correct-answer (nth (:choices q) (:correct q))
                           :explanation (:explanation q)}))
                      questions)
        missed (filterv (fn [q] (not= (get answers (:id q)) (:correct q))) questions)]
    {:all-correct? (empty? missed)
     :results results
     :missed missed}))

(defn- grade-and-show-results!
  "Grade answers and set results state. Tutorial completion is NOT
   granted here anymore — passing the quiz admits the student to the
   practice drill, and passing a drill round completes the tutorial."
  [_level questions answers]
  (let [{:keys [results missed]} (grade-quiz questions answers)]
    (state/set-quiz-results! results missed)))

(defn- scroll-to-top!
  "Reagent :ref callback for a tutorial scroll container.

   Paging sections swaps new text into a container that keeps its old
   scrollTop, so a student who read to the bottom of one section lands at
   the bottom of the next. The container is keyed on the section index so
   this fires on every section change, whatever navigated there."
  [el]
  (when el
    (set! (.-scrollTop el) 0)
    (when-let [body (.closest el ".tutorial-body")]
      (set! (.-scrollTop body) 0))))

(defn tutorial-reader
  "Paginated section reader for tutorial content. On the first section
   Previous becomes Back, and `on-back` returns to the lesson's page;
   there was no way backwards from here but the X."
  [sections section-index on-prev on-next on-take-quiz review-only? & [on-back]]
  (let [current-section (nth sections section-index nil)
        total (count sections)
        is-first? (= section-index 0)
        is-last? (= section-index (dec total))]
    [:div.tutorial-reader
     [:div.tutorial-reader-header
      [:span.section-indicator (str "Section " (inc section-index) " of " total)]]
     [:div.tutorial-reader-content
      {:key section-index :ref scroll-to-top!}
      [:h2.tutorial-section-heading (:heading current-section)]
      [render-markdown (:content current-section)]]
     [:div.tutorial-reader-footer
      [:button.nav-btn.prev
       {:disabled (and is-first? (nil? on-back))
        :on-click (if is-first? on-back on-prev)}
       (if is-first? "← Back" "Previous")]
      [:div.section-dots
       (for [i (range total)]
         ^{:key i}
         [:span.section-dot
          {:class (when (= i section-index) "active")
           :on-click #(state/set-tutorial-quiz-section! i)}])]
      (cond
        ;; Review only: close button on last page
        (and is-last? review-only?)
        [:button.nav-btn.start
         {:on-click #(state/close-tutorial-quiz!)}
         "Close"]
        ;; Last section: take quiz button
        is-last?
        [:button.nav-btn.start
         {:on-click on-take-quiz}
         "Take Quiz"]
        ;; Otherwise: next button
        :else
        [:button.nav-btn.next
         {:on-click on-next}
         "Next"])]]))

(defn quiz-component
  "Renders MC quiz questions with radio buttons. `on-back` returns to the
   reading, for a student who wants to look something up first."
  [questions answers on-answer on-submit retry? & [on-back]]
  (let [all-answered? (every? #(contains? answers (:id %)) questions)]
    [:div.quiz-container
     [:h2.quiz-title (if retry? "Retry Missed Questions" "Tutorial Quiz")]
     [:p.quiz-instruction (if retry?
                            "Answer the questions you missed. Take your time!"
                            "Answer all questions, then click Submit.")]
     [:div.quiz-questions
      (for [[idx q] (map-indexed vector questions)]
        ^{:key (:id q)}
        [:div.quiz-question
         [:p.question-text (str (inc idx) ". " (:question q))]
         [:div.choices
          (for [[cidx choice] (map-indexed vector (:choices q))]
            ^{:key cidx}
            [:label.choice
             {:class (when (= (get answers (:id q)) cidx) "selected")}
             [:input {:type "radio"
                      :name (name (:id q))
                      :checked (= (get answers (:id q)) cidx)
                      :on-change #(on-answer (:id q) cidx)}]
             [:span.choice-text choice]])]])]
     [:div.quiz-actions
      (when on-back
        [:button.quiz-back-btn {:on-click on-back} "← Back to the reading"])
      [:button.quiz-submit-btn
       {:disabled (not all-answered?)
        :on-click on-submit}
       "Submit Answers"]]]))

(defn quiz-results-display
  "Shows quiz results. If all correct: success. If some wrong: corrections + retry."
  [results missed level on-continue on-retry]
  (let [all-correct? (empty? missed)
        correct-count (count (filter :correct? results))
        total (count results)]
    [:div.quiz-results
     (if all-correct?
       ;; All correct - success
       [:div.quiz-success
        [:h2 "Tutorial Complete!"]
        [:p.success-message (str "You answered all " total " questions correctly.")]
        [:button.quiz-continue-btn
         {:on-click on-continue}
         "Continue to Practice"]]
       ;; Some wrong - show corrections
       [:div.quiz-corrections
        [:h2 "Review Your Answers"]
        [:p.score-message (str "You got " correct-count " of " total " correct. Review the missed questions below:")]
        [:div.correction-items
         (for [result (filter #(not (:correct? %)) results)]
           ^{:key (:question result)}
           [:div.correction-item
            [:p.correction-question (:question result)]
            [:div.correction-answers
             [:div.your-answer
              [:span.answer-label "Your answer: "]
              [:span.answer-text.incorrect (:user-answer result)]]
             [:div.correct-answer
              [:span.answer-label "Correct answer: "]
              [:span.answer-text.correct (:correct-answer result)]]
             [:p.explanation [process-inline (str (:explanation result))]]]])]
        [:button.quiz-retry-btn
         {:on-click on-retry}
         "Try Again"]])]))

(defn lesson-title
  "A lesson's name without its level number. The numbers are keys; the
   pilot shows position in the sequence, not a number."
  [level]
  (some-> (:title (tutorials/get-level-tutorial level))
          (str/replace #"^Level \d+:\s*" "")))

(defn tutorial-quiz-flow
  "Full-screen overlay orchestrating all tutorial-quiz phases."
  []
  (let [tq-state (state/tutorial-quiz-state)
        level (:level tq-state)
        phase (:phase tq-state)
        section-idx (:section-index tq-state)
        answers (:quiz-answers tq-state)
        results (:quiz-results tq-state)
        missed (:missed-questions tq-state)
        retry? (:retry-round tq-state)
        review-only? (:review-only? tq-state)
        tutorial (tutorials/get-level-tutorial level)
        sections (:sections tutorial)
        ;; For retry, only show missed questions; otherwise show all
        quiz-questions (if retry?
                         missed
                         (:quiz tutorial))]
    [:div.tutorial-overlay
     [:div.tutorial-modal.tutorial-quiz-modal
      [:div.tutorial-header
       [:h1 (if (state/lessons-mode?) (lesson-title level) (:title tutorial))]
       [:p.subtitle (:subtitle tutorial)]
       [:button.tutorial-close-btn
        {:on-click #(state/close-tutorial-quiz!)}
        "X"]]

      [:div.tutorial-body
       (case phase
         :reading
         [tutorial-reader sections section-idx
          #(do (api/note-section-left! {:level level :index section-idx
                                        :heading (:heading (nth sections section-idx nil))
                                        :direction "back"})
               (state/set-tutorial-quiz-section! (dec section-idx)))
          #(do (api/note-section-left! {:level level :index section-idx
                                        :heading (:heading (nth sections section-idx nil))
                                        :direction "on"})
               (state/set-tutorial-quiz-section! (inc section-idx)))
          #(state/advance-to-quiz!)
          review-only?
          #(state/close-tutorial-quiz!)]

         :quiz
         [quiz-component quiz-questions answers
          state/set-quiz-answer!
          #(grade-and-show-results! level quiz-questions answers)
          retry?
          #(state/back-to-reading! (dec (count sections)))]

         :results
         [quiz-results-display results missed level
          ;; on-continue (all correct): in Year 1, into the practice
          ;; drill — unledgered problems with complete feedback; passing
          ;; a round unlocks recording. Elsewhere (Year 2 level gates,
          ;; review), quiz success completes the tutorial directly.
          (fn []
            (state/close-tutorial-quiz!)
            (when-not review-only?
              (if (or (state/guided-mode?) (state/lessons-mode?))
                (if (tutorials/reporting-lesson? level)
                  (api/start-reporting-round! level)
                  (do
                    (state/start-drill! level (tutorials/drill-config level))
                    (state/clear-feedback!)
                    (api/fetch-problem! level)))
                (api/complete-tutorial! level))))
          ;; on-retry (some wrong)
          (fn []
            (state/start-retry-round!))]

         ;; Default fallback
         [:div "Unknown phase: " (str phase)])]]]))

(defn- vocabulary-slot
  "The cumulative lexicon, with today's additions marked.

   Computed from what the server actually offers at this level, never
   authored, so it cannot drift from the sentence builder. Each
   assertion carries its own :level, so the ones new here are the ones
   whose level IS this level -- and \"no new words today\" is a
   legitimate and important thing for this panel to say.

   \"From previous lessons\" follows the sequence, not the numbers: the
   numbers are keys, and Reporting (9) comes before Adjusting Entries
   (5), whose words are not yet the student's (Matt, 2026-10-09). A
   lesson that shows a word without teaching it says so in its
   orientation's :words-note."
  [level]
  (let [all (->> (or (seq (state/vocabulary))
                     ;; Pre-vocabulary fallback: the unlocked subset. It
                     ;; cannot see words above the student's level, so
                     ;; "no new words" is only trustworthy from the
                     ;; table above.
                     (mapcat val (state/available-assertions)))
                 (remove #(held-codes (keyword (:code %)))))
        new? (fn [a] (= level (:level a 0)))
        fresh (filter new? all)
        ;; Words from lessons still ahead are not "already yours".
        earlier (set (tutorials/earlier-lessons level))
        known (filter #(contains? earlier (:level % 0)) all)
        note  (get-in (tutorials/get-level-tutorial level) [:orientation :words-note])]
    [:div.or-slot
     [:h5 "The words you can use"]
     (if (seq fresh)
       [:p.or-new
        [:span.or-label "New here: "]
        (str/join ", " (map :label fresh))]
       [:p.or-new.or-none
        (if note
          (process-inline note)
          "No new words in this lesson. Everything below, rearranged — which is where the interesting accounts come from.")])
     (when (seq known)
       [:p.or-known
        [:span.or-label "From previous lessons: "]
        (str/join ", " (sort (map :label known)))])]))

(defn orientation-panel
  "What this level lets the business say, before the student decides
   whether they already know it.

   Six slots (CLOSING-ENTRY-STUDY.md §4). The trap is slot 3: a
   procedure over accounts would import exactly the pedagogy this
   platform replaces, so the protocol is a way of READING an event and
   never resolves to an account before the assertions are made. The
   minimal pair is the centerpiece -- two sentences differing in one
   word, landing in two accounts -- and it is the sharpest thing we can
   show a student who is about to ask whether they already know this."
  [level]
  (let [o (tutorials/orientation-for level)]
    [:div.orientation
     (when-let [f (:framing o)]
       [:p.or-framing (process-inline f)])
     [vocabulary-slot level]

     (when-let [steps (seq (:protocol o))]
       [:div.or-slot
        [:h5 (or (:protocol-heading o) "How to read an event")]
        [:ol.or-protocol
         (doall (for [[i st] (map-indexed vector steps)]
                  ^{:key i} [:li (process-inline st)]))]])

     (when-let [ex (:example o)]
       [:div.or-slot
        [:h5 "Example"]
        [:p.or-narrative (process-inline (:narrative ex))]
        [assertion-lines (:assertions ex)]
        [journal-lines (:entry ex)]])

     (when-let [p (:pair o)]
       [:div.or-slot.or-pair
        [:h5 (or (:pair-heading o) "The same words, a different account")]
        [:p.or-pair-same (process-inline (:same p))]
        [:div.or-pair-rows
         (doall
           ;; :c when a lesson has a third case (Level 0: equipment).
           (for [k [:a :b :c] :let [side (get p k)] :when side]
             ^{:key k}
             [:div.or-pair-row
              [:span.or-pair-when (process-inline (:when side))]
              [:span.or-pair-arrow "→"]
              [:span.or-pair-becomes (process-inline (:becomes side))]]))]
        [:p.or-pair-point (process-inline (:point p))]])

     (when-let [e (:effect o)]
       [:div.or-slot
        [:h5 "What changes"]
        ;; Two rows, where double-entry can only draw three boxes. The
        ;; second is the one no journal entry anywhere records.
        [:div.or-effect-row
         [:span.or-effect-label "What the business holds"]
         [:span.or-effect-text (process-inline (:holds e))]]
        [:div.or-effect-row
         [:span.or-effect-label "What it may or must do"]
         [:span.or-effect-text (process-inline (:may-or-must e))]]])

     (when-let [r (:reminder o)]
       [:p.or-reminder (process-inline r)])]))

(defn- read-again-button
  "A lesson's reading, opened for review; nothing when there is no lesson."
  [level]
  (when level
    [:button.gate-nav-btn
     {:on-click #(do (api/start-section-clock!)
                     (state/start-tutorial-quiz! level :review-only? true))}
     (str "← Read " (lesson-title level) " again")]))

(defn tutorial-gate
  "Gate overlay shown when tutorial hasn't been completed for this level."
  [level]
  (let [tutorial (tutorials/get-level-tutorial level)]
    [:div.tutorial-gate
     [:div.gate-content
      ;; Backwards from here: the welcome page, and the lesson before this
      ;; one to read again. Matt passed the welcome page and had no way
      ;; back to it (2026-10-06).
      (when (state/lessons-mode?)
        [:div.gate-nav
         [:button.gate-nav-btn {:on-click #(state/open-welcome!)} "← About this course"]
         [read-again-button (last (tutorials/earlier-lessons level))]])
      [:h2 (if (state/lessons-mode?)
             (lesson-title level)
             (str "Welcome to " (:title tutorial)))]
      [:p (:subtitle tutorial)]
      ;; The orientation IS this screen, not a step before or after it.
      ;; The gate asks the student to decide whether they already know
      ;; this level; it used to ask that over a title, a subtitle and one
      ;; line of boilerplate, which made "do I already know this?" a
      ;; gamble rather than a judgment. Both exits are unchanged.
      [orientation-panel level]
      [:p.gate-choose "Read the tutorial, or take the practice round straight away."]
      [:button.gate-start-btn
       {:on-click #(do (api/start-section-clock!)
                       (state/start-tutorial-quiz! level))}
       "Start Tutorial"]
      ;; ALEKS-derived test-out (ALEKS-DERIVED-MECHANICS.md §1): the drill
      ;; is already the mastery instrument, so placement needs no new one —
      ;; challenge the practice round directly; the same bar applies, and a
      ;; dead round routes back into the reading. Guided mode only: that's
      ;; where the drill flow lives.
      (when (or (state/guided-mode?) (state/lessons-mode?))
        [:button.gate-testout-btn
         {:on-click #(if (tutorials/reporting-lesson? level)
                       (api/start-reporting-round! level)
                       (do
                         (state/start-drill! level (tutorials/drill-config level)
                                             :entry-path :test-out)
                         (state/clear-feedback!)
                         (api/fetch-problem! level)))}
         "Think you already know this? Skip to the practice round"])
      ;; If at least L0 completed, let them go back to a completed level
      (when (and (pos? level) (not (state/lessons-mode?)))
        [:p.gate-hint "Or switch to a level you've already completed."])]]))

(defn tutorial-review-button
  "Button to re-read a completed tutorial."
  [level]
  [:button.tutorial-review-btn
   {:on-click #(do (api/start-section-clock!)
                   (state/start-tutorial-quiz! level :review-only? true))
    :title "Review this level's tutorial"}
   "Review Tutorial"])

(defn stage-progress-indicator
  "Shows progress through stages and current stage status."
  []
  (let [current-stage (state/current-stage)
        all-stages (tutorials/all-stages)]
    [:div.stage-progress
     (for [stage all-stages]
       (let [success-count (state/get-stage-success-count stage)
             mastery-required (tutorials/get-mastery-required stage)
             is-current? (= stage current-stage)
             is-complete? (>= success-count mastery-required)
             is-locked? (> stage current-stage)]
         ^{:key stage}
         [:div.stage-indicator
          {:class (str (when is-current? "current ")
                       (when is-complete? "complete ")
                       (when is-locked? "locked "))}
          [:span.stage-num stage]
          (when (and is-current? (not is-complete?))
            [:span.stage-progress-dots
             (for [i (range mastery-required)]
               ^{:key i}
               [:span.progress-dot {:class (when (< i success-count) "filled")}])])
          (when is-complete?
            [:span.checkmark "✓"])]))]))

(defn tutorial-modal
  "Modal overlay displaying tutorial content for the current stage."
  []
  (let [current-stage (state/current-stage)
        stage-data (tutorials/get-stage current-stage)
        tutorial (:tutorial stage-data)
        sections (:sections tutorial)
        section-idx (state/tutorial-section-index)
        current-section (get sections section-idx)
        total-sections (count sections)
        is-last-section? (= section-idx (dec total-sections))
        is-first-section? (= section-idx 0)]
    [:div.tutorial-overlay
     [:div.tutorial-modal
      [:div.tutorial-header
       [:h1 (:title stage-data)]
       [:p.subtitle (:subtitle stage-data)]
       [:div.section-indicator
        (str "Section " (inc section-idx) " of " total-sections)]]

      [:div.tutorial-content
       {:key section-idx :ref scroll-to-top!}
       [:h2 (:heading current-section)]
       [render-markdown (:content current-section)]]

      [:div.tutorial-footer
       [:div.tutorial-nav
        [:button.nav-btn.prev
         {:disabled is-first-section?
          :on-click #(state/set-tutorial-section-index! (dec section-idx))}
         "← Previous"]

        [:div.section-dots
         (for [i (range total-sections)]
           ^{:key i}
           [:span.section-dot
            {:class (when (= i section-idx) "active")
             :on-click #(state/set-tutorial-section-index! i)}])]

        (if is-last-section?
          [:button.nav-btn.start
           {:on-click (fn []
                        (state/mark-tutorial-viewed! current-stage)
                        (state/set-show-tutorial! false))}
           "Start Learning →"]
          [:button.nav-btn.next
           {:on-click #(state/set-tutorial-section-index! (inc section-idx))}
           "Next →"])]]]]))

(defn tutorial-trigger-button
  "Button to re-open the tutorial for current stage."
  []
  (let [current-stage (state/current-stage)
        stage-data (tutorials/get-stage current-stage)]
    [:button.tutorial-trigger
     {:on-click (fn []
                  (state/set-tutorial-section-index! 0)
                  (state/set-show-tutorial! true))}
     [:span.help-icon "?"]
     [:span.btn-text (str "Review " (:title stage-data))]]))

(defn stage-advancement-notification
  "Shows when student advances to a new stage."
  []
  (let [current-stage (state/current-stage)
        stage-data (tutorials/get-stage current-stage)]
    [:div.stage-notification
     [:div.notification-content
      [:span.celebration "🎉"]
      [:h3 "Stage Complete!"]
      [:p (str "You've mastered Stage " (dec current-stage) ". Ready for " (:title stage-data) "?")]
      [:button.start-btn
       {:on-click (fn []
                    (state/set-tutorial-section-index! 0)
                    (state/set-show-tutorial! true))}
       "Start Next Stage"]]]))

;; ==================== Transaction Confirmation ====================

(defn transaction-confirmation
  "Shows a confirmation message after successfully completing a transaction."
  []
  (when-let [tx (state/last-completed-transaction)]
    (let [je (:journal-entry tx)
          vars (:variables tx)
          amount (:amount vars)]
      [:div.transaction-confirmation
       [:div.confirmation-header
        [:span.checkmark "✓"]
        [:span.message "Transaction recorded successfully!"]
        [:button.dismiss-btn
         {:on-click #(state/clear-last-completed-transaction!)}
         "Dismiss"]]
       ;; Show the journal entry
       (when je
         [:div.confirmation-je
          [:h4 "Journal Entry:"]
          [:table.je-table
           [:tbody
            [:tr.je-debit
             [:td.je-account (:debit je)]
             [:td.je-amount (str "$" amount)]
             [:td ""]]
            [:tr.je-credit
             [:td.je-account (str "\u00A0\u00A0\u00A0\u00A0" (:credit je))]  ;; Indent credit
             [:td ""]
             [:td.je-amount (str "$" amount)]]]]])])))

(defn account-row
  "Render a single account row in a statement."
  [{:keys [account balance]}]
  [:tr
   [:td.account-name account]
   [:td.account-balance (format-currency balance)]])

;; ==================== Report Builder ====================
;; Students compose reports over their own recorded events.
;; Sentence-builder surface + read-only DSL mirror; free preview,
;; deliberate record. See REPORT-BUILDER-DESIGN.md.

(def rb-assertion-types
  [:provides :receives :consumes :creates :requires :expects :allows])

(def rb-exemplars
  {:accrual
   {:label "Accrual revenue"
    :authority "ASC-606"
    :blurb "Revenue when you provide the goods — even if the cash comes later. Forward-looking assertions are excluded."
    :composition {:include-types #{:provides :receives}
                  :exclude-types #{:requires :expects :allows}
                  :unit-filter "monetary"
                  :op "sum" :aggregate-type "receives"
                  :allowed-by "ASC-606" :basis "accrual" :category "revenue"
                  :report-name ""}}
   :cash
   {:label "Cash revenue"
    :authority "IRC-451"
    :blurb "Revenue when the cash arrives. Same events, different walk."
    :composition {:include-types #{:receives}
                  :exclude-types #{:requires :expects}
                  :unit-filter "monetary"
                  :op "sum" :aggregate-type "receives"
                  :allowed-by "IRC-451" :basis "cash-received" :category "revenue"
                  :report-name ""}}})

(defn rb-chip
  "A toggleable assertion-type chip."
  [group atype]
  (let [selected? (contains? (get (state/rb-composition) group #{}) atype)]
    [:button.rb-chip
     {:class (str (when selected? "active ")
                  (when (= group :exclude-types) "exclude"))
      :on-click #(state/rb-toggle-type! group atype)}
     (name atype)]))

(defn rb-dsl-mirror
  "Read-only pipe-DSL rendering of the current composition.
   Students read the query language before they ever write it."
  []
  (let [{:keys [include-types exclude-types unit-filter
                date-from date-to op aggregate-type]} (state/rb-composition)
        line (fn [& parts] (apply str parts))]
    [:pre.rb-dsl
     (str "events\n"
          (when (seq include-types)
            (line " |> filter(" (clojure.string/join ", " (map name include-types)) ")\n"))
          (when (or unit-filter (seq date-from) (seq date-to))
            (line " |> where("
                  (clojure.string/join ", "
                    (cond-> []
                      unit-filter (conj (str "receives in " unit-filter))
                      (seq date-from) (conj (str "from " date-from))
                      (seq date-to) (conj (str "to " date-to))))
                  ")\n"))
          (when (seq exclude-types)
            (line " |> exclude(" (clojure.string/join ", " (map name exclude-types)) ")\n"))
          (line " |> " op "(" aggregate-type ")"))]))

(defn rb-preview-panel
  "Preview result + matched events (the pattern's extension)."
  []
  (let [preview (state/rb-preview)
        previewing? (state/rb-previewing?)]
    [:div.rb-preview
     [:div.rb-preview-header
      [:button.rb-preview-btn
       {:on-click #(api/rb-preview!)
        :disabled previewing?}
       (if previewing? "Previewing..." "Preview")]
      (when preview
        [:span.rb-preview-result
         (if-let [result (:result preview)]
           (str "Result: " (format-currency (:value result))
                "  (" (:count preview) " event"
                (when (not= 1 (:count preview)) "s") ")")
           (str "Result: — (" (:count preview 0) " events matched)"))])]
     (when (and preview (seq (:events preview)))
       [:table.rb-events-table
        [:thead [:tr [:th "Date"] [:th "Event"] [:th "Assertions"]]]
        [:tbody
         (for [ev (:events preview)]
           ^{:key (:event-id ev)}
           [:tr
            [:td (:date ev)]
            [:td.rb-event-id (:event-id ev)]
            [:td (clojure.string/join ", " (:assertion-types ev))]])]])
     (when (and preview (zero? (:count preview 0)))
       [:p.rb-empty "No events match this pattern yet. Loosen the filters, or go record some business."])]))

(defn rb-record-controls
  "Deliberate recording: naming, authority, basis, and the confirm."
  []
  (let [comp* (state/rb-composition)
        preview (state/rb-preview)
        recorded (state/rb-recorded)]
    [:div.rb-record
     [:div.rb-record-fields
      [:label "Report name "
       [:input {:type "text" :placeholder "(optional)"
                :value (:report-name comp*)
                :on-change #(state/rb-set-field! :report-name (-> % .-target .-value))}]]
      [:label "Under authority "
       [:input {:type "text" :placeholder "e.g. ASC-606"
                :value (:allowed-by comp*)
                :on-change #(state/rb-set-field! :allowed-by (-> % .-target .-value))}]]
      [:label "Basis "
       [:select {:value (:basis comp*)
                 :on-change #(state/rb-set-field! :basis (-> % .-target .-value))}
        (for [b ["accrual" "cash-received" "earned" "estimation" "declared"]]
          ^{:key b} [:option {:value b} b])]]]
     [:button.rb-record-btn
      {:disabled (nil? preview)
       :title (when (nil? preview) "Preview first — know what you're recording")
       :on-click #(when (js/confirm
                          "Recording makes this report part of your permanent record, with your name on it as the asserter. Record it?")
                    (api/rb-record!))}
      "Record this report"]
     (when recorded
       [:div.rb-recorded-confirm
        [:strong "Recorded: "] (:event-id recorded)
        (when-let [r (:result recorded)]
          (str " — " (format-currency (:value r))
               " from " (count (:input-ids recorded)) " events"))
        [:p.rb-recorded-note
         "Your report is now an event in your record — with its selection logic, its result, and your name attached. Find it under My Reports."]])]))

(defn rb-my-reports
  "Recorded reports as expandable ledger events, with click-through to
   the input events each report used."
  []
  (let [reports (state/rb-my-reports)
        expanded (state/rb-expanded-report)
        detail (state/rb-input-event-detail)]
    [:div.rb-my-reports
     [:h4 "My Reports"]
     (if (seq reports)
       [:div
        (for [rep reports]
          (let [id (:event-id rep)
                open? (= expanded id)]
            ^{:key id}
            [:div.rb-report-entry
             [:div.rb-report-row
              {:on-click #(do (state/set-rb-expanded-report! (when-not open? id))
                              (state/set-rb-input-event-detail! nil))}
              [:span.rb-report-toggle (if open? "▾" "▸")]
              [:span.rb-report-id id]
              [:span.rb-report-date (:date rep)]]
             (when open?
               [:div.rb-report-detail
                [:p.rb-detail-label "The report's own assertions (selection logic travels with the result):"]
                [:pre.rb-detail-json
                 (.stringify js/JSON (clj->js (:aalp-assertions rep)) nil 2)]
                (when (seq (:targets rep))
                  [:div
                   [:p.rb-detail-label "Built from these events (click one):"]
                   [:div.rb-target-chips
                    (for [t (:targets rep)]
                      ^{:key t}
                      [:button.rb-target-chip
                       {:on-click #(api/fetch-rb-input-event! t)}
                       t])]
                   (when detail
                     [:pre.rb-detail-json
                      (.stringify js/JSON (clj->js detail) nil 2)])])])]))]
       [:p.rb-empty "No recorded reports yet. Compose one above — preview until it says what you mean, then record it."])]))

(defn report-builder-panel
  "The Report Builder overlay: exemplars, sentence-style composer,
   DSL mirror, preview, record, and My Reports."
  []
  (let [comp* (state/rb-composition)]
    [:div.report-builder
     [:div.rb-header
      [:h2 "Report Builder"]
      [:p.rb-tagline "Your events are recorded. How you report them is up to you."]
      [:button.close-statements
       {:on-click #(state/set-show-report-builder! false)}
       "×"]]

     ;; Stage 1: exemplars
     [:div.rb-exemplars
      [:span.rb-exemplars-label "Start from a standard: "
      (for [[k {:keys [label authority blurb composition]}] rb-exemplars]
        ^{:key k}
        [:button.rb-exemplar-card
         {:class (when (= k (state/rb-active-exemplar)) "active")
          :title blurb
          :on-click #(do (state/rb-load-composition! composition k)
                         (api/rb-preview!))}
         [:strong label] [:span.rb-exemplar-auth authority]])
      [:button.rb-exemplar-card.blank
       {:on-click #(state/rb-clear!)}
       "Blank"]]]

     ;; Stage 2/3: the sentence-style composer
     [:div.rb-composer
      [:div.rb-line
       [:span.rb-line-label "Collect events where I "]
       (for [t rb-assertion-types]
         ^{:key (str "inc-" (name t))} [rb-chip :include-types t])]
      [:div.rb-line
       [:span.rb-line-label "received in "]
       [:select {:value (or (:unit-filter comp*) "")
                 :on-change #(state/rb-set-field! :unit-filter
                                                  (not-empty (-> % .-target .-value)))}
        [:option {:value ""} "any units"]
        [:option {:value "monetary"} "money"]
        [:option {:value "physical"} "physical units"]]
       [:span.rb-line-label " between "]
       [:input {:type "date" :value (or (:date-from comp*) "")
                :on-change #(state/rb-set-field! :date-from
                                                 (not-empty (-> % .-target .-value)))}]
       [:span.rb-line-label " and "]
       [:input {:type "date" :value (or (:date-to comp*) "")
                :on-change #(state/rb-set-field! :date-to
                                                 (not-empty (-> % .-target .-value)))}]]
      [:div.rb-line
       [:span.rb-line-label "excluding events with "]
       (for [t rb-assertion-types]
         ^{:key (str "exc-" (name t))} [rb-chip :exclude-types t])]
      [:div.rb-line
       [:span.rb-line-label "then "]
       [:select {:value (:op comp*)
                 :on-change #(state/rb-set-field! :op (-> % .-target .-value))}
        [:option {:value "sum"} "sum"]
        [:option {:value "count"} "count"]
        [:option {:value "avg"} "average"]]
       [:span.rb-line-label " the "]
       [:select {:value (:aggregate-type comp*)
                 :on-change #(state/rb-set-field! :aggregate-type (-> % .-target .-value))}
        (for [t ["receives" "provides" "consumes" "creates"]]
          ^{:key t} [:option {:value t} t])]
       [:span.rb-line-label " amounts"]]]

     ;; The DSL mirror: same composition, read as a query
     [:div.rb-dsl-section
      [:span.rb-dsl-label "as a query:"]
      [rb-dsl-mirror]]

     [rb-preview-panel]
     [rb-record-controls]
     [rb-my-reports]]))

(defn financial-statements-panel
  "Display the generated financial statements."
  []
  (let [statements (state/financial-statements)]
    (if (nil? statements)
      [:div.statements-loading
       [:p "Loading financial statements..."]]
      (let [bs (:balance-sheet statements)
            is (:income-statement statements)
            tx-count (:transaction-count statements)
            as-of (:as-of-date statements)]
        [:div.financial-statements
         [:div.statements-header
          [:h2 "Financial Statements"]
          (when as-of
            [:p.as-of-date "As of " as-of " (" tx-count " transactions)"])
          [:button.close-statements
           {:on-click #(state/set-show-statements! false)}
           "×"]]

         (if (zero? tx-count)
           [:div.no-transactions
            [:p "No transactions recorded yet."]
            [:p "Complete some transactions in the simulation to see your financial statements."]]

           [:div.statements-content
            ;; Income Statement
            [:div.statement-section
             [:h3 "Income Statement"]
             [:table.statement-table
              [:thead
               [:tr [:th "Account"] [:th "Amount"]]]
              [:tbody
               ;; Revenues
               (when (seq (:revenues is))
                 [:<>
                  [:tr.section-header [:td {:colSpan 2} "Revenue"]]
                  (for [rev (:revenues is)]
                    ^{:key (:account rev)} [account-row rev])
                  [:tr.subtotal
                   [:td "Total Revenue"]
                   [:td.account-balance (format-currency (get-in is [:totals :revenue]))]]])

               ;; Expenses
               (when (seq (:expenses is))
                 [:<>
                  [:tr.section-header [:td {:colSpan 2} "Expenses"]]
                  (for [exp (:expenses is)]
                    ^{:key (:account exp)} [account-row exp])
                  [:tr.subtotal
                   [:td "Total Expenses"]
                   [:td.account-balance (format-currency (get-in is [:totals :expenses]))]]])

               ;; Net Income
               [:tr.total-row
                [:td [:strong "Net Income"]]
                [:td.account-balance {:class (if (neg? (get-in is [:totals :net-income])) "negative" "positive")}
                 (format-currency (get-in is [:totals :net-income]))]]]]]

            ;; Balance Sheet
            [:div.statement-section
             [:h3 "Balance Sheet"]
             [:table.statement-table
              [:thead
               [:tr [:th "Account"] [:th "Amount"]]]
              [:tbody
               ;; Assets
               (when (seq (:assets bs))
                 [:<>
                  [:tr.section-header [:td {:colSpan 2} "Assets"]]
                  (for [asset (:assets bs)]
                    ^{:key (:account asset)} [account-row asset])])

               ;; Contra-Assets
               (when (seq (:contra-assets bs))
                 [:<>
                  (for [ca (:contra-assets bs)]
                    ^{:key (:account ca)}
                    [:tr
                     [:td.account-name.contra (str "Less: " (:account ca))]
                     [:td.account-balance.contra (str "(" (format-currency (:balance ca)) ")")]])])

               [:tr.subtotal
                [:td "Total Assets"]
                [:td.account-balance (format-currency (get-in bs [:totals :net-assets]))]]

               ;; Liabilities
               (when (seq (:liabilities bs))
                 [:<>
                  [:tr.section-header [:td {:colSpan 2} "Liabilities"]]
                  (for [liab (:liabilities bs)]
                    ^{:key (:account liab)} [account-row liab])
                  [:tr.subtotal
                   [:td "Total Liabilities"]
                   [:td.account-balance (format-currency (get-in bs [:totals :liabilities]))]]])

               ;; Equity
               (when (seq (:equity bs))
                 [:<>
                  [:tr.section-header [:td {:colSpan 2} "Equity"]]
                  (for [eq (:equity bs)]
                    ^{:key (:account eq)} [account-row eq])
                  [:tr.subtotal
                   [:td "Total Equity"]
                   [:td.account-balance (format-currency (get-in bs [:totals :equity]))]]])

               [:tr.total-row
                [:td [:strong "Total Liabilities + Equity"]]
                [:td.account-balance (format-currency (get-in bs [:totals :liabilities-and-equity]))]]]]]

            ;; Balance check
            (let [assets (get-in bs [:totals :net-assets])
                  liab-eq (get-in bs [:totals :liabilities-and-equity])
                  balanced? (= assets liab-eq)]
              [:div.balance-check {:class (if balanced? "balanced" "unbalanced")}
               (if balanced?
                 [:span "✓ Balance Sheet is balanced"]
                 [:span "⚠ Balance Sheet is not balanced (difference: "
                  (format-currency (- assets liab-eq)) ")"])])])]))))

(defn simulation-content
  "Main content for simulation mode."
  []
  (let [pending (state/pending-transaction)
        last-tx (state/last-completed-transaction)
        show-tutorial? (state/show-tutorial?)
        show-statements? (state/show-statements?)
        level (state/current-level)
        tq-active? (state/tutorial-quiz-active?)
        tutorial-done? (state/tutorial-completed? level)]
    [:div.simulation-container
     ;; Tutorial quiz overlay (when active)
     (when tq-active?
       [tutorial-quiz-flow])

     ;; Tutorial modal overlay (when active — legacy simulation tutorials)
     (when show-tutorial?
       [tutorial-modal])

     ;; Financial statements overlay (when active)
     (when show-statements?
       [:div.statements-overlay
        [financial-statements-panel]])

     ;; Report Builder overlay (when active)
     (when (state/show-report-builder?)
       [:div.statements-overlay
        [report-builder-panel]])

     ;; Stage progress bar at top
     [:div.stage-progress-bar
      [stage-progress-indicator]
      [tutorial-trigger-button]]

     ;; Gate simulation content behind tutorial completion
     (if tutorial-done?
       [:<>
        ;; A sale with no cost against it stops the simulation the same
        ;; way it stops the Guided Year: nothing new begins, and no
        ;; period closes, until the record says which goods went out.
        (when-let [owed (state/simulation-costing)]
          [:div.simulation-costing
           [costing-owed-panel owed api/submit-simulation-costing!]])
        [:div.simulation-top
         [business-dashboard]
         ;; When no pending transaction, show ledger directly below dashboard
         (when-not pending
           [:div.ledger-inline
            ;; Show confirmation if just completed a transaction
            [transaction-confirmation]
            [:div.ledger-section
             [:h3 "Transaction Ledger"]
             [ledger-view]]])
         [action-selection-panel]]
        ;; When there's a pending transaction, show the three-column layout
        [:div.simulation-main
         (when pending
           [:div.three-column-layout
            [transaction-summary-panel]
            [sentence-builder]
            [feedback-panel]])]
        [:div.simulation-actions
         [:button.statements-btn
          {:on-click #(do
                        (api/fetch-financial-statements!)
                        (state/set-show-statements! true))}
          "View Financial Statements"]
         (if (>= level 3)
           [:button.statements-btn.rb-open-btn
            {:title (str "You have " (count (state/ledger))
                         " events. What was your revenue?")
             :on-click #(do
                          (api/fetch-my-reports!)
                          (state/set-show-report-builder! true))}
            "Report Builder"]
           [:span.rb-locked
            {:title "Reach Level 3 (sales) — then your ledger has revenue worth reporting."}
            "🔒 Report Builder unlocks at Level 3"])
         [:button.reset-btn
          {:on-click #(when (js/confirm "Reset your business? This will clear all progress.")
                       (api/reset-simulation! nil)
                       (state/reset-tutorial-state!))}
          "Reset Business"]]]
       ;; Tutorial not completed — show gate
       [tutorial-gate level])]))

(defn mode-toggle
  "Toggle between practice and simulation modes."
  []
  (let [mode (state/app-mode)]
    [:div.mode-toggle
     [:span "Mode:"]
     [:button.mode-btn
      {:class (when (= mode :practice) "active")
       :on-click #(do
                    (state/set-app-mode! :practice)
                    (api/fetch-assertions! (state/current-level))
                    (api/fetch-problem! (state/current-level)))}
      "Practice"]
     [:button.mode-btn
      {:class (when (= mode :simulation) "active")
       :on-click #(do
                    (state/set-app-mode! :simulation)
                    (state/set-current-problem! nil)  ;; Clear practice problem
                    (state/clear-feedback!)
                    ;; Initialize tutorial state if not already set
                    (when-not (state/tutorial-viewed? (state/current-stage))
                      (state/init-tutorial-state!))
                    (api/fetch-simulation-state!)
                    (api/fetch-action-schemas!)  ;; Fetch action parameter schemas
                    (api/fetch-ledger!)
                    (api/fetch-assertions! (state/current-level)))}
      "Simulation"]]))

(defn simulation-header []
  (let [user (state/user)]
    [:div.user-header
     [:div.user-info
      [:span.user-email (:email user)]
      [:span.year2-badge "Year 2 — Your company"]]
     [:button.logout-button
      {:on-click #(api/logout!)}
      "Sign Out"]]))

;; ==================== The Guided Year (Year 1) ====================
;; Scripted days recorded as-asserted (no verdicts — consequences surface
;; at period close), corridor decisions auto-entered with their derived
;; records. Replaces the practice/simulation mode toggle with a two-act
;; arc: Year 1 guided, Year 2 the autonomous simulation.

(defn guided-progress []
  (let [day (state/guided-day)
        total (max 1 (:total day 1))
        n (:day day 1)]
    [:div.guided-progress
     [:span.guided-progress-label (str "Year 1 · Day " n " of " total)]
     [:div.guided-progress-track
      [:div.guided-progress-fill
       {:style {:width (str (* 100 (/ (dec n) total)) "%")}}]]]))

(defn guided-vitals []
  (let [bs (state/business-state)]
    (when bs
      [:div.guided-vitals
       [:span "Cash: " (format-currency (:cash bs))]
       [:span "Materials: " (or (:raw-materials bs) 0)]
       [:span "Finished: " (or (:finished-goods bs) 0)]])))

(defn guided-status-panel
  "Right column before recording: day context and business vitals.
   Deliberately verdict-free — the record commits as asserted."
  []
  (let [day (state/guided-day)]
    [:div.feedback-panel.guided-status
     [:h3 (str "Day " (:day day))]
     [guided-vitals]
     [:p.guided-hint
      "Record what happened using assertions. Your entry goes into the
       ledger exactly as you record it — the journal entry it produces
       appears once it's in the books."]
     ;; The record button lives here because this panel is what the
     ;; guided day renders. It used to live only in `feedback-panel`,
     ;; which the guided layout does not use -- so Year 1 could be
     ;; written but never committed.
     [:button.primary.guided-record-btn
      {:on-click #(api/submit-guided-answer!)
       :disabled (empty? (keys (state/selected-assertions)))}
      "Record Transaction"]]))

(defn guided-result-panel
  "After recording: neutral confirmation, the posted ledger line, and
   the derived record (the dual-fluency artifact)."
  []
  (let [result (state/guided-result)
        je (:journal-entry result)]
    [:div.feedback-panel.guided-result
     [:h3 (if (:auto-entered result) "Decision recorded" "Transaction recorded")]
     (when (:auto-entered result)
       [:p.guided-auto-narrative (:narrative result)])
     (when (and (:debit je) (:credit je))
       [:div.guided-ledger-line
        [:h4 "Posted to your ledger"]
        [:p.guided-je-pair "DR " (:debit je) " — CR " (:credit je)]])
     [derived-je-panel]
     [:button.primary.guided-continue-btn
      {:on-click #(api/guided-continue!)}
      "Continue →"]]))

(defn guided-gate-view
  "A corridor decision: bounded choice, transaction auto-enters."
  []
  (let [qty (r/atom nil)]
    (fn []
      (let [day (state/guided-day)
            gate (:gate day)
            bs (state/business-state)
            q (or @qty (:min gate))
            total (* q (:unit-price gate))]
        [:div.guided-gate
         [:h2 (str "Day " (:day day) " — A decision")]
         [:p.gate-prompt (:prompt gate)]
         [:div.gate-controls
          [:label.gate-qty-label "How many? "
           [:input.gate-qty-input
            {:type "number"
             :min (:min gate)
             :max (:max gate)
             :value q
             :on-change #(let [v (js/parseInt (.. % -target -value))]
                           (reset! qty (if (js/isNaN v) nil v)))}]]
          [:div.gate-summary
           [:span "Unit price: " (format-currency (:unit-price gate))]
           [:span.gate-total "Total: " (format-currency total)]
           ;; Signed: format-currency drops it, and an overdrawn business
           ;; read as one with money in the bank.
           (when bs
             [:span "Cash on hand: " (when (neg? (:cash bs)) "−") (format-currency (:cash bs))])]
          [:button.primary.gate-buy-btn
           {:on-click #(api/submit-guided-gate! q)
            :disabled (or (< q (:min gate)) (> q (:max gate)))}
           (str "Buy " q " from " (:vendor gate))]
          [:p.gate-bounds-hint
           (if (< (:max gate) (:min gate))
             (str "Cash on hand does not cover the smallest order, " (:min gate) " for "
                  (format-currency (* (:min gate) (:unit-price gate))) ".")
             (str "Between " (:min gate) " and " (:max gate) "."))]]]))))

(defn costing-owed-panel
  "The books owe a cost match. Same panel either side of the year
   boundary: the sale is already recorded, and what is outstanding is
   saying which goods went out.

   `submit!` takes (entry-id batch on-refused) and differs only in which
   endpoint it posts to."
  [owed submit!]
  (let [refused (r/atom nil)]
    (fn [owed submit!]
      [:div.costing-step
       [:div.costing-header
        [:h4 "Before the books move on: cost this sale"]
        [:p.costing-why
         "You recorded this sale, and the revenue is in your books. The goods that "
         "earned it had a cost, and GAAP requires that cost to sit against this sale "
         "rather than drift into a later period. Your record is the only thing that "
         "can say what they cost — so say which goods went out."]]
       [:p.costing-narrative (:narrative owed)]
       [:p.costing-asked
        (str "You provided " (:quantity owed) " "
             (str/replace (str (:item owed)) "-" " ")
             " on " (:date owed) ". Which did they come out of?")]
       (if (seq (:holdings owed))
         [:table.costing-lots
          [:thead [:tr [:th ""] [:th "Batch"] [:th "Date"] [:th "What it holds"] [:th "Left"] [:th "Each"]]]
          [:tbody
           (doall
             (for [h (:holdings owed)]
               ^{:key (:id h)}
               [:tr.costing-lot
                {:on-click #(do (reset! refused nil)
                                (submit! (:entry-id owed) (:id h)
                                         (fn [why] (reset! refused why))))}
                [:td.costing-radio "○"]
                [:td.costing-id (:id h)]
                [:td (:date h)]
                [:td (str/replace (str (name (:item h))) "-" " ")]
                [:td.costing-num (:left h)]
                [:td.costing-num (when (:unit-cost h) (format-currency (:unit-cost h)))]]))]]
         [:p.costing-empty "Your record holds no goods to cost this against."])
       (when-let [why @refused]
         [:p.costing-verdict why])])))

(defn guided-costing-view
  "The year does not move on with a sale half-recorded. The sale is
   already in the books -- it committed when the student asserted it,
   because a sale can be booked without its cost -- and what is owed is
   the matching. Enforcement at the close, where real systems put it."
  []
  [costing-owed-panel (state/guided-day) api/submit-costing!])

(defn drill-view
  "A practice round: other companies' problems, full feedback, a bar to
   pass. Shared by the lessons and the Guided Year, which differ only in
   what passing opens."
  [level]
  (let [{:keys [attempted correct round round-size pass-count
                streak streak-pass]} (state/drill-state)
        goal (if (state/lessons-mode?) "to finish this lesson." "to start recording.")]
    [:div.drill-container
     [:div.drill-header
      ;; The same way back as the lesson's page. Matt, passing the welcome
      ;; page mid-round, landed here with only a small "Review Tutorial"
      ;; at the bottom to find the reading by (2026-10-06).
      (when (state/lessons-mode?)
        [:div.gate-nav
         [read-again-button level]
         [read-again-button (last (tutorials/earlier-lessons level))]])
      [:h2 (str "Practice round " round)]
      [:p.drill-sandbox-note
       (str (if (state/lessons-mode?)
              "Each problem is a different company with its own books"
              "Other people's businesses, not SP's: each problem is a different company with its own books")
            ", and nothing carries over between problems. Mistakes here are free. Get "
            pass-count " of " round-size
            (if streak-pass
              (str " right — or " streak-pass " in a row — " goal)
              (str " right " goal)))]
      [:div.drill-progress
       (str "This round: " correct " correct of " attempted " attempted"
            (when (and streak-pass (>= streak 2))
              (str " · " streak " in a row")))]
      (when-not (state/lessons-mode?)
        [tutorial-review-button level])]
     [:div.three-column-layout
      [narrative-panel]
      [sentence-builder]
      [feedback-panel]]]))

(defn guided-app-content []
  (let [day (state/guided-day)
        level (:level day 0)
        completed? (state/tutorial-completed? level)
        tq-active? (state/tutorial-quiz-active?)
        result (state/guided-result)]
    [:div.app-container.guided-mode
     [:header
      [:div.header-left
       [:h1 "SP's T-Shirt Business"]]
      [:div.user-header
       [:div.user-info
        [:span.user-email (:email (state/user))]
        [guided-progress]]
       [:button.reset-btn
        {:on-click #(when (js/confirm "Restart Year 1 from Day 1? This clears your business and ledger.")
                      (api/reset-simulation! nil)
                      (state/reset-tutorial-state!))}
        "Restart Year"]
       [:button.logout-button
        {:on-click #(api/logout!)}
        "Sign Out"]]]
     ;; Tutorial quiz overlay (when active)
     (when tq-active?
       [tutorial-quiz-flow])
     (cond
       ;; The walkthrough takes over while it is running. It teaches; the
       ;; drill still certifies, so this is a path through the same
       ;; machinery rather than a replacement for it.
       (state/walkthrough-active?)
       [:div.walkthrough-container
        [walkthrough-panel]
        [:div.two-column-layout
         [:div
          [chain-panel (state/walkthrough-events) "The chain — what the business has said so far"]
          [sentence-builder]]
         ;; derived-je-panel carries its own heading; adding another
         ;; printed "What your assertions produce" twice, one above the
         ;; other.
         [:div.walkthrough-entry
          [derived-je-panel]]]]

       ;; Practice drill: unledgered problems with complete feedback,
       ;; between the tutorial quiz and Year 1 recording
       (state/drill-active?)
       [drill-view level]

       ;; Level boundary: the new level's tutorial gates the next day
       (not completed?)
       [:div
        [tutorial-gate level]
        [:div.practice-toolbar [walkthrough-start-button]]]

       ;; A recording result is showing
       result
       (if (:auto-entered result)
         [:div.guided-result-solo [guided-result-panel]]
         [:div.two-column-layout
          [narrative-panel]
          [guided-result-panel]])

       ;; The books are held until a recorded sale has its cost matched
       (= "costing" (:entry-type day))
       [guided-costing-view]

       ;; Corridor decision
       (= "gate" (:entry-type day))
       [guided-gate-view]

       ;; Scripted transaction to record
       (= "transaction" (:entry-type day))
       [:div.three-column-layout
        [narrative-panel]
        [sentence-builder]
        [guided-status-panel]]

       :else
       [:div.loading-container
        [:div.loading-spinner]
        [:p "Loading your business year..."]])]))

(defn simulation-app-content []
  [:div.app-container.simulation-mode
   [:header
    [:div.header-left
     [:h1 "SP's T-Shirt Business"]]
    [simulation-header]]
   [simulation-content]])

(defn practice-app-content []
  (let [problem (state/current-problem)
        is-construct? (= (:problem-type problem) "construct")
        level (state/current-level)
        completed? (state/tutorial-completed? level)
        tq-active? (state/tutorial-quiz-active?)]
    [:div.app-container
     [:header
      [:div.header-left
       [:h1 "Assertive Accounting Learning Platform"]]
      [:div.user-header
       [:div.user-info
        [:span.user-email (:email (state/user))]
        [mode-toggle]
        [progress-panel]]
       [:button.logout-button
        {:on-click #(api/logout!)}
        "Sign Out"]]]
     ;; Tutorial quiz overlay (when active)
     (when tq-active?
       [tutorial-quiz-flow])
     ;; Gate or content
     (if completed?
       [:div
        [:div.practice-toolbar
         [tutorial-review-button level]]
        [:div {:class (if is-construct? "two-column-layout" "three-column-layout")}
         [narrative-panel]
         (when-not is-construct?
           [sentence-builder])
         [feedback-panel]]]
       [tutorial-gate level])]))

;; ==================== The lessons (pilot flow) ====================
;; The tutorial levels in sequence, each: orientation, tutorial and quiz,
;; practice round, then a check-in -- what the student can now say, and a
;; short look back at earlier lessons. No level numbers on screen: the
;; bar shows where the student is in the sequence.

(defn lesson-progress-bar []
  (let [levels  (tutorials/all-levels)
        current (api/next-lesson)]
    [:div.lesson-progress
     [:div.lesson-track
      (doall
        (for [l levels]
          (let [done? (state/tutorial-completed? l)
                here? (= l current)]
            ^{:key (str "lesson-" l)}
            [:button.lesson-step
             {:class (cond done? "done" here? "current" :else "ahead")
              :title (str (lesson-title l)
                          (cond done? " — done; click to review"
                                here? " — you are here; click to read it"
                                :else ""))
              :disabled (not (or done? here?))
              :on-click #(when (or done? here?)
                           (api/start-section-clock!)
                           (state/start-tutorial-quiz! l :review-only? true))}])))]
     [:div.lesson-now
      (if current (lesson-title current) "All lessons complete")]]))

(defn- review-lesson-button [level label]
  [:button.secondary
   {:on-click #(do (api/start-section-clock!)
                   (state/start-tutorial-quiz! level :review-only? true))}
   label])

(defn checkin-view
  "After a lesson: what it added, then a look back."
  []
  (let [{:keys [level phase drill summary results served]} (state/checkin)
        earlier? (seq (tutorials/earlier-lessons level))
        next-l   (api/next-lesson)
        continue! #(do (state/end-checkin!)
                       (state/clear-feedback!)
                       (state/set-current-problem! nil)
                       (api/enter-lessons!))
        continue-label (if next-l (str "On to " (lesson-title next-l) " →") "Finish →")]
    (case phase
      :summary
      [:div.checkin
       [:h2 (str (lesson-title level) " — done")]
       (when (:attempted drill)
         [:p.checkin-round (str "Practice round: " (:correct drill) " of " (:attempted drill) " right.")])
       (let [words (->> (state/vocabulary)
                        (filter #(contains? (set (tutorials/checkin-levels level)) (:level %)))
                        (remove #(held-codes (keyword (:code %)))))]
         [:div.checkin-section
          [:h3 "What you can now say"]
          (if (seq words)
            [:p.checkin-words
             (interpose ", " (for [w words]
                               ^{:key (str (:code w))}
                               [:code (name (:code w))]))]
            [:p "No new words in this lesson: the ones you already had, arranged to say new things."])])
       (when (seq summary)
         [:div.checkin-section
          [:h3 "What it records"]
          [:table.checkin-entries
           [:tbody
            (for [c summary]
              ^{:key (str (:classification c))}
              [:tr
               [:td (:description c)]
               [:td.checkin-entry
                (str/join "; " (for [e (:entry c)] (str "DR " (:debit e) " / CR " (:credit e))))]])]]])
       (when-let [{:keys [point] :as pair} (:pair (tutorials/orientation-for level))]
         [:div.checkin-section
          [:h3 "Ones to remember"]
          ;; Written for the orientation, which renders markdown; plain
          ;; text here, so the emphasis marks go.
          (for [side (keep pair [:a :b :c])]
            ^{:key (:becomes side)}
            [:p (str/replace (str (:when side)) "**" "") " → " [:strong (:becomes side)]])
          [:p.checkin-point (str/replace (str point) "**" "")]])
       [:div.checkin-actions
        (if earlier?
          [:button.primary
           {:on-click #(do (state/set-checkin-phase! :retention)
                           (api/fetch-retention-problem! level))}
           "A quick look back →"]
          [:button.primary {:on-click continue!} continue-label])]]

      :retention
      [:div.drill-container
       [:div.drill-header
        [:h2 "A quick look back"]
        [:p.drill-sandbox-note
         (str "Problem " (max 1 (count served)) " of " state/retention-size
              ", from earlier lessons. It doesn't count against you — it shows what has stuck.")]]
       [:div.three-column-layout
        [narrative-panel]
        [sentence-builder]
        [feedback-panel]]]

      :results
      (let [right  (count (filter :correct? results))
            misses (remove :correct? results)]
        [:div.checkin
         [:h2 "Looking back"]
         [:p.checkin-round (str right " of " (count results) " right.")]
         (if (seq misses)
           [:div.checkin-section
            [:h3 "Worth another look"]
            [:ul.checkin-misses
             (doall
               (for [[i {:keys [template-level description]}] (map-indexed vector misses)]
                 ^{:key (str "miss-" i)}
                 [:li
                  (or description "A pattern from an earlier lesson")
                  (when-let [t (lesson-title template-level)]
                    [:span " — from " [:em t] " "
                     [review-lesson-button template-level "Review it"]])]))]]
           [:p "Everything from earlier lessons held up."])
         [:div.checkin-actions
          [:button.primary {:on-click continue!} continue-label]]])

      nil)))

(defn lessons-complete-view []
  [:div.checkin
   [:h2 "All lessons complete"]
   [:p "You have worked through every lesson. Any of them can be read again:"]
   [:ul.checkin-lessons
    (for [l (tutorials/all-levels)]
      ^{:key (str "done-" l)}
      [:li (lesson-title l) " " [review-lesson-button l "Review"]])]])

;; ==================== The reporting lesson's round ====================
;; One company's year on the left, the task and the composer on the right.
;; A report is composed from chips -- conditions to collect by, conditions
;; to leave out by, and a total -- previews freely, and is checked by what
;; it collects (reporting.clj; SELECTION-AND-CALCULATION.org). The words
;; come from the server with the record (:criteria, :totals).

(def ^:private report-names
  {:accrual-revenue "Accrual revenue" :cash-revenue "Cash revenue"
   :accrual-cogs "Cost of goods sold (accrual)" :cash-cogs "Cost of goods sold (cash)"})

(defn- chip-phrase [vocab {:keys [kind value]}]
  (or (some #(when (and (= kind (:kind %)) (= value (:value %))) (:phrase %)) (:criteria vocab))
      (str kind " " value)))

(defn- total-phrase [vocab v]
  (some #(when (= v (:value %)) (:phrase %)) (:totals vocab)))

(defn- without-nth [v i]
  (vec (concat (take i v) (drop (inc i) v))))

(defn- chip-list
  "The chips of one clause, removable when set-comp! is given."
  [vocab comp clause set-comp!]
  (let [chips (get comp clause)]
    [:span.rp-chips
     (if (seq chips)
       (doall
         (for [[i c] (map-indexed vector chips)]
           ^{:key (str (name clause) "-" (:kind c) "-" (:value c))}
           [:span.rp-chip (chip-phrase vocab c)
            (when set-comp!
              [:button.remove-assertion
               {:title "Remove this condition"
                :on-click #(set-comp! (update comp clause without-nth i))}
               "×"])]))
       (when-not set-comp! [:span.rp-chip.empty "anything"]))]))

(defn- add-chip-menu
  "The conditions not yet in this clause, grouped by the question they
   ask. Choosing one adds it."
  [vocab comp clause set-comp! placeholder]
  (let [present (set (map (juxt :kind :value) (get comp clause)))]
    [:select.inline-select.unset.rp-add
     {:value ""
      :on-change #(let [v (.. % -target -value)]
                    (when (seq v)
                      (let [[k val] (str/split v #"/" 2)]
                        (set-comp! (update comp clause (fnil conj []) {:kind k :value val})))))}
     [:option {:value ""} placeholder]
     (doall
       (for [g (partition-by :group (:criteria vocab))]
         ^{:key (:group (first g))}
         [:optgroup {:label (:group (first g))}
          (doall
            (for [c g :when (not (present [(:kind c) (:value c)]))]
              ^{:key (str (:kind c) "/" (:value c))}
              [:option {:value (str (:kind c) "/" (:value c))} (:phrase c)]))]))]))

(defn report-composer
  "A report as a sentence of chips. Read-only when set-comp! is nil. The
   'but not' clause shows once the task allows it, or one is present."
  [vocab comp set-comp! {:keys [excludes?]}]
  (let [ro?      (nil? set-comp!)
        show-ex? (or excludes? (seq (:excludes comp)))
        total    (get-in comp [:calc :total])]
    [:div.rp-composer {:class (when ro? "read-only")}
     [:span "Collect events where "]
     [chip-list vocab comp :includes set-comp!]
     (when-not ro? [add-chip-menu vocab comp :includes set-comp! "add a condition…"])
     (when show-ex?
       [:span.rp-clause
        [:span ", but not where "]
        [chip-list vocab comp :excludes set-comp!]
        (when-not ro? [add-chip-menu vocab comp :excludes set-comp! "leave out…"])])
     [:span "; then total "]
     (if ro?
       [:span.rp-chip (or (total-phrase vocab total) "?")]
       [:select.inline-select
        {:value (or total "") :class (when-not total "unset")
         :on-change #(let [v (.. % -target -value)]
                       (set-comp! (assoc-in comp [:calc :total] (when (seq v) v))))}
        [:option {:value ""} "what?"]
        (for [{:keys [value phrase]} (:totals vocab)]
          ^{:key value} [:option {:value value} phrase])])
     [:span "."]]))

(defn- report-mirror
  "The composition as the query it is, read before anyone writes one."
  [vocab comp]
  [:pre.rb-dsl
   (str "events\n"
        (apply str (for [c (:includes comp)] (str " |> where(" (chip-phrase vocab c) ")\n")))
        (apply str (for [c (:excludes comp)] (str " |> exclude(" (chip-phrase vocab c) ")\n")))
        " |> sum(" (or (total-phrase vocab (get-in comp [:calc :total])) "?") ")")])

(defn- report-figure-line [preview]
  (when preview
    [:p.rp-figure
     (if (:figure preview)
       (str "Comes to " (format-currency (:figure preview)) ", from " (:count preview) " event"
            (when (not= 1 (:count preview)) "s") ".")
       "Collects nothing yet.")]))

(defn- report-record-panel
  "The company's year, and the reports in it -- the company's own, and
   the student's once composed right. The events the report in front of
   the student collects are marked."
  [collected]
  (let [{:keys [company blurb events reports]} (:record (state/reporting))
        in? (set collected)]
    [:div.rp-record
     [:h3 (str company " — the record")]
     [:p.rp-blurb blurb]
     [:table.rp-events
      [:tbody
       (for [e events]
         ^{:key (:id e)}
         [:tr {:class (when (in? (:id e)) "collected")}
          [:td.rp-id (:id e)] [:td.rp-date (:date e)]
          [:td (:counterparty e)] [:td.rp-says (:says e)]])
       (for [r reports]
         ^{:key (:id r)}
         [:tr.report
          [:td.rp-id (:id r)] [:td.rp-date (:date r)]
          [:td (:by r)] [:td.rp-says (:says r)]])]]]))

(defn- grade-panel [grade]
  (when grade
    [:div.rp-grade {:class (if (:correct? grade) "right" "wrong")}
     [:p [:strong (if (:correct? grade) "Composed right." "Not yet.")]
      (when (:figure grade) (str " It comes to " (format-currency (:figure grade)) "."))]
     (when (seq (:messages grade))
       [:ul (for [[i m] (map-indexed vector (:messages grade))]
              ^{:key i} [:li m])])]))

(defn- compose-task
  "A report to compose, checked by what it collects."
  [task heading prompt {:keys [excludes?]}]
  (let [{:keys [composition previews grades record]} (state/reporting)
        grade (get grades task)
        set-comp! (fn [c]
                    (state/set-reporting-composition! c)
                    (state/set-reporting-grade! task nil)
                    (api/preview-report! task c))]
    [:div.rp-task
     [:h3 heading]
     [:p prompt]
     [report-composer record composition set-comp! {:excludes? excludes?}]
     [report-mirror record composition]
     [report-figure-line (get previews task)]
     [grade-panel grade]
     [:div.checkin-actions
      (if (:correct? grade)
        [:button.primary {:on-click #(state/next-reporting-step!)} "Next →"]
        [:button.primary {:on-click #(api/grade-report! task {:composition composition})
                          :disabled (not (and (seq (:includes composition))
                                              (get-in composition [:calc :total])))}
         "Check this report"])]]))

(defn- margin-row
  "A gross profit as the difference of two reports in the record."
  [margin label]
  (let [{:keys [margins grades record]} (state/reporting)
        reports (:reports record)
        [a b] [(get-in margins [margin :first]) (get-in margins [margin :second])]
        sel (fn [slot v]
              [:select.inline-select
               {:value (or v "") :class (when-not v "unset")
                :on-change #(do (state/set-reporting-margin! margin slot (keyword (.. % -target -value)))
                                (state/set-reporting-grade! margin nil))}
               [:option {:value ""} "which report?"]
               (for [r reports]
                 ^{:key (:id r)}
                 [:option {:value (:key r)} (str (:name r) (when (= "you" (:by r)) " (yours)"))])])]
    [:div.rp-margin
     [:p [:strong label] " = " [sel :first (some-> a name)] " − " [sel :second (some-> b name)]
      " " [:button.secondary {:on-click #(api/grade-report! margin {:inputs [a b]})
                              :disabled (not (and a b))} "Check"]]
     [grade-panel (get grades margin)]]))

(defn reporting-view
  "The reporting lesson's round."
  [level]
  (let [{:keys [step previews record reading]} (state/reporting)
        reports   (:reports record)
        exemplars (remove #(= "you" (:by %)) reports)
        showing   (or reading "accrual-revenue")
        collected (case step
                    :read (:collected (first (filter #(= (:key %) showing) reports)))
                    (:accrual-cogs :cash-cogs :goods-received :goods-out-to-date) (:collected (get previews step))
                    nil)]
    [:div.drill-container
     [:div.drill-header
      [:h2 "Reporting practice"]
      [:p.drill-sandbox-note "One company's year, the same for everyone. Reports preview freely as you build them; each one is checked by what it collects and what it totals, not by its figure alone."]]
     [:div.two-column-layout.rp-layout
      [report-record-panel collected]
      [:div.rp-side
       (case step
         :read
         [:div.rp-task
          [:h3 "Read two reports"]
          [:p "Both ask what Harbor Line earned from selling goods in 2026. They are in its record, dated the last day of the year. Click one to see which events it collects."]
          (doall
            (for [r exemplars]
              ^{:key (:id r)}
              [:div.rp-exemplar {:class (when (= (:key r) showing) "showing")
                                 :on-click #(swap! state/app-state assoc-in [:reporting :reading] (:key r))}
               [:h4 (:name r)]
               [report-composer record (:composition r) nil {}]
               [:p.rp-figure (str "Comes to " (format-currency (:figure r)) ", from " (:count r) " events.")]]))
          [:p.checkin-point "The November credit sale to Harbor Youth League is in the first and not the second; January's collection from Ridgeway, for a sale made in 2025, is in the second and not the first."]
          [:div.checkin-actions
           [:button.primary {:on-click #(do (state/set-reporting-composition! {:includes [] :excludes [] :calc {}})
                                            (state/next-reporting-step!))}
            "Now compose one →"]]]

         :accrual-cogs
         [compose-task :accrual-cogs "Compose: cost of goods sold, accrual basis"
          "From blank. What did the goods Harbor Line sold in 2026 cost it? On the accrual basis the cost counts when the goods go out, paid for or not. Add the conditions an event must meet to be collected, then say what to total."
          {}]

         :cash-cogs
         [compose-task :cash-cogs "Change it: cost of goods sold, tax cash basis"
          "Your accrual report is below. Under the tax cash method a cost counts in the year the goods are sold only if they have been paid for — the later of the two. Change one thing: a report can also say what to leave out."
          {:excludes? true}]

         :gross-margin
         (let [grades (:grades (state/reporting))]
           [:div.rp-task
            [:h3 "Build both gross profits"]
            [:p "Gross margin is revenue less the cost of the goods sold, on the same basis. Build each from the reports now in the record — the company's two, and your two."]
            [margin-row :accrual-gross-margin "Gross margin (accrual)"]
            [margin-row :cash-gross-margin "Gross margin (cash)"]
            (when (and (:correct? (:accrual-gross-margin grades)) (:correct? (:cash-gross-margin grades)))
              [:div.checkin-actions
               [:button.primary {:on-click #(do (state/set-reporting-composition! state/empty-composition)
                                                (state/next-reporting-step!))}
                "Now a balance →"]])])

         :goods-received
         [compose-task :goods-received "Compose: goods received, at cost, to the report date"
          "A balance-sheet figure is as of a date, not for a period. Start with everything that came in: the goods Harbor Line received on or before December 31 — this year's and last year's alike — and what they cost it."
          {:excludes? true}]

         :goods-out-to-date
         [compose-task :goods-out-to-date "Change it: goods out, at cost, to the report date"
          "The same date, the other direction: every lot of goods that went out on or before December 31, whoever it went to, at what it cost. A sale takes goods off the shelf, and so does a return to a supplier. Your previous report is below; change what it collects and what it totals."
          {:excludes? true}]

         :ending-inventory
         (let [grades (:grades (state/reporting))]
           [:div.rp-task
            [:h3 "Build ending inventory"]
            [:p "What came in and has not gone out is what is on hand. Ending inventory is the goods received, at cost, less the goods that went out, at cost — both to the same date. It is the Merchandise Inventory the balance sheet carries at December 31."]
            [margin-row :ending-inventory "Ending inventory"]
            (when (:correct? (:ending-inventory grades))
              [:div.checkin-actions
               [:button.primary {:on-click #(state/next-reporting-step!)} "Finish →"]])])

         :done
         [:div.rp-task
          [:h3 "The year, reported two ways — and a balance"]
          [:p "You composed the cost of goods sold from blank, changed its basis by leaving one thing out, built both gross profits from reports in the record, and then asked a different kind of question — not what happened this year, but what is on hand at its end — with the same words and one change of date. Same events; different questions; every answer true."]
          [:div.checkin-actions
           [:button.primary.drill-pass-btn
            {:on-click #(do (api/complete-tutorial! level)
                            (state/end-reporting!)
                            (state/start-checkin! level {})
                            (api/fetch-lesson-summary! level))}
            "Lesson complete →"]]]
         nil)]]]))

;; ==================== The capstone's own year ====================
;; Record one company's year, review and correct it, report on it
;; (capstone.clj). The books are the student's own throughout.

(defn- capstone-entry-panel
  "The live entry and the button that records it. While the year is first
   being recorded there is no verdict; a revision is told whether it now
   says what the transaction says."
  []
  (let [{:keys [phase verdict]} (state/capstone)]
    [:div.column.feedback-panel
     [:h2 "Your entry"]
     [derived-je-panel {:provisional? true}]
     (when (and (= :correct phase) verdict)
       [:div.rp-grade {:class (if (:matches? verdict) "right" "wrong")}
        [:p [:strong (if (:matches? verdict) "This entry now says what happened." "This entry still differs from what happened.")]]
        (when-not (:matches? verdict)
          [:ul (for [h (:hints verdict)] ^{:key h} [:li h])])])
     [:div.actions
      [:button.primary {:on-click #(api/capstone-record!)
                        :disabled (empty? (keys (state/selected-assertions)))}
       (if (= :correct phase) "Record the revision" "Record this entry")]
      (when (= :correct phase)
        [:button.secondary {:on-click #(do (state/set-capstone-correcting! nil nil)
                                           (state/set-current-problem! nil)
                                           (state/set-capstone-phase! :review))}
         "Back to the review"])]]))

(defn- capstone-books-panel
  "The books as the student has kept them."
  [collected]
  (let [{:keys [company books]} (:data (state/capstone))
        in? (set collected)]
    [:div.rp-record
     [:h3 (str company " — your books")]
     [:table.rp-events
      [:tbody
       (for [e books]
         ^{:key (:id e)}
         [:tr {:class (when (in? (:id e)) "collected")}
          [:td.rp-id (:id e)] [:td.rp-date (:date e)]
          [:td (:counterparty e)] [:td.rp-says (:says e)]])]]]))

(def ^:private capstone-reports
  [[:accrual-revenue "Accrual revenue" "What Campus Threads earned from selling goods in 2026, on the accrual basis."]
   [:accrual-cogs "Cost of goods sold (accrual)" "What the goods it sold in 2026 cost it."]
   [:cash-revenue "Cash revenue" "What it received from customers in 2026 — the tax cash basis."]
   [:cash-cogs "Cost of goods sold (cash)" "The cost it may deduct for 2026 under the tax cash method."]])

(defn- capstone-compare [compare]
  (when compare
    [:div.cp-compare
     [:p "Your books: " [:strong (format-currency (:yours compare))]
      ". Books with every entry right: " [:strong (format-currency (:right compare))] "."]
     (cond
       (seq (:entries compare))
       [:p "The difference comes from " (str/join ", " (:entries compare))
        ". Those entries do not say what happened, and the report reads what they say."]
       (seq (:unaffected compare))
       [:p "They agree. " (str/join ", " (:unaffected compare))
        " still differs from what happened — but not in anything this report totals."]
       :else
       [:p "They agree: every entry this report reads says what happened."])]))

(defn- capstone-report-task [task label prompt]
  (let [{:keys [composition previews grades data]} (state/capstone)
        grade (get grades task)
        set-comp! (fn [c]
                    (state/set-capstone-composition! c)
                    (state/set-capstone-grade! task nil)
                    (api/capstone-preview! task c))]
    [:div.rp-task
     [:h3 label]
     [:p prompt]
     [report-composer data composition set-comp! {:excludes? true}]
     [report-mirror data composition]
     [report-figure-line (get previews task)]
     [grade-panel grade]
     (when (:correct? grade) [capstone-compare (:compare grade)])
     [:div.checkin-actions
      (if (:correct? grade)
        [:button.primary {:on-click #(let [i (.indexOf (mapv first capstone-reports) task)
                                           nxt (get capstone-reports (inc i))]
                                       (if nxt
                                         (state/set-capstone-task! (first nxt))
                                         (state/set-capstone-task! :gross-margin)))}
         "Next →"]
        [:button.primary {:on-click #(api/capstone-grade! task {:composition composition})
                          :disabled (not (and (seq (:includes composition))
                                              (get-in composition [:calc :total])))}
         "Check this report"])]]))

(defn- capstone-margin-row [margin label]
  (let [{:keys [margins grades]} (state/capstone)
        a (get-in margins [margin :first]) b (get-in margins [margin :second])
        sel (fn [slot v]
              [:select.inline-select
               {:value (or (some-> v name) "") :class (when-not v "unset")
                :on-change #(do (state/set-capstone-margin! margin slot (keyword (.. % -target -value)))
                                (state/set-capstone-grade! margin nil))}
               [:option {:value ""} "which report?"]
               (for [[k n] report-names] ^{:key (name k)} [:option {:value (name k)} n])])]
    [:div.rp-margin
     [:p [:strong label] " = " [sel :first a] " − " [sel :second b] " "
      [:button.secondary {:on-click #(api/capstone-grade! margin {:inputs [a b]})
                          :disabled (not (and a b))} "Check"]]
     [grade-panel (get grades margin)]
     (when (:correct? (get grades margin)) [capstone-compare (:compare (get grades margin))])]))

(defn capstone-view
  "The capstone's own year."
  [level]
  (let [{:keys [phase data task previews grades]} (state/capstone)
        txs (:transactions data)
        recorded (count (filter :entry txs))]
    [:div.drill-container
     [:div.drill-header
      [:h2 (case phase
             :record "Your year: recording"
             (:review :correct) "Your year: review and correct"
             :report "Your year: reporting"
             "Your year")]
      [:p.drill-sandbox-note (:blurb data)]
      (when (= :record phase)
        [:div.drill-progress (str "Transaction " (min (inc recorded) (count txs)) " of " (count txs)
                                  ". Nothing tells you as you go — books do not. You will see every entry again before you report.")])]
     (case phase
       (:record :correct)
       [:div.three-column-layout
        [narrative-panel]
        [sentence-builder]
        [capstone-entry-panel]]

       :review
       (let [differs (count (remove :matches? txs))]
         [:div.rp-task.cp-review
          [:h3 (if (zero? differs)
                 "Every entry says what happened."
                 (str differs " of " (count txs) " entries differ from what happened."))]
          [:p "Each is checked against the transaction it records. Revise any of them — or leave them, and see what they do to the reports."]
          [:table.rp-events.cp-entries
           [:tbody
            (for [tx txs]
              ^{:key (:id tx)}
              [:tr {:class (if (:matches? tx) "ok" "differs")}
               [:td.rp-id (:id tx)] [:td.rp-date (:date tx)]
               [:td (:narrative tx)]
               [:td.cp-status (if (:matches? tx) "✓" "⚑ differs")
                (when (:corrected? tx) [:span.cp-revised " (revised)"])]
               [:td [:button.secondary {:on-click #(api/capstone-revise! (:id tx))} "Revise"]]])]]
          [:div.checkin-actions
           [:button.primary {:on-click #(do (state/set-capstone-phase! :report)
                                            (state/set-capstone-task! :accrual-revenue))}
            "Report on your books →"]]])

       :report
       [:div.two-column-layout.rp-layout
        [capstone-books-panel (:collected (get previews task))]
        [:div.rp-side
         (if (= :gross-margin task)
           [:div.rp-task
            [:h3 "Both gross profits, from your reports"]
            [capstone-margin-row :accrual-gross-margin "Gross margin (accrual)"]
            [capstone-margin-row :cash-gross-margin "Gross margin (cash)"]
            (when (and (:correct? (:accrual-gross-margin grades)) (:correct? (:cash-gross-margin grades)))
              [:div.checkin-actions
               [:button.primary {:on-click #(state/set-capstone-phase! :done)} "Finish →"]])]
           (let [[k label prompt] (first (filter #(= task (first %)) capstone-reports))]
             [capstone-report-task k label prompt]))]]

       :done
       [:div.rp-task
        [:h3 "Campus Threads' 2026, in your books"]
        [:p "You kept a year's books, checked them, corrected what you chose to, and reported on them on two bases. Where a report differs from the one correct books give, you know which entries it comes from."]
        [:div.checkin-actions
         [:button.primary.drill-pass-btn
          {:on-click #(do (api/complete-tutorial! level)
                          (state/end-capstone!)
                          (state/set-current-problem! nil)
                          (state/start-checkin! level {})
                          (api/fetch-lesson-summary! level))}
          "Course complete →"]]]
       nil)]))

(defn- welcome-view
  "What accounting by assertion is. Once, before the first lesson's gate;
   afterward from the header's \"About this course\", where the button
   reads Back instead of Begin."
  []
  (let [{:keys [heading body lessons-heading lessons button]} tutorials/welcome
        reopened? (state/welcomed?)]
    [:div.tutorial-gate.welcome-page
     [:div.gate-content
      [:h2 heading]
      [render-markdown body]
      [:h3 lessons-heading]
      [render-markdown lessons]
      [:button.gate-start-btn
       {:on-click #(if reopened?
                     (state/close-welcome!)
                     (api/welcome-seen!))}
       (if reopened? "Back" button)]]]))

(defn lessons-app-content []
  (let [level (state/current-level)
        welcome? (or (not (state/welcomed?)) (state/welcome-open?))]
    [:div.app-container.lessons-mode
     [:header
      [:div.header-left
       [:h1 "Assertive Accounting"]
       (when (and (state/welcomed?) (not welcome?))
         [:button.about-course-btn
          {:on-click #(state/open-welcome!)
           :title "The welcome page, again"}
          "About this course"])]
      [:div.user-header
       [:div.user-info
        [:span.user-email (:email (state/user))]]
       [:button.logout-button
        {:on-click #(api/logout!)}
        "Sign Out"]]]
     (when-not welcome? [lesson-progress-bar])
     (when (state/tutorial-quiz-active?)
       [tutorial-quiz-flow])
     (cond
       welcome?                   [welcome-view]
       (state/checkin)            [checkin-view]
       (state/reporting-active?)  [reporting-view level]
       (state/capstone-active?)   [capstone-view level]
       (state/drill-active?)      [drill-view level]
       (nil? (api/next-lesson)) [lessons-complete-view]
       :else                   [tutorial-gate level])]))

(defn- server-error-bar
  "A failed request the student could not act on, said out loud."
  []
  (when-let [msg (state/server-error)]
    [:div.server-error-bar
     [:span "Something went wrong talking to the server, and the screen may be behind: " msg]
     [:button.server-error-dismiss {:on-click #(state/clear-server-error!) :title "Dismiss"} "×"]]))

(defn main-app []
  (let [loading? (:loading? @state/app-state)
        logged-in? (state/logged-in?)
        mode (state/app-mode)]
    [:<>
     [server-error-bar]
     (cond
      ;; Show loading spinner during session restore
      (and loading? (not logged-in?))
      [:div.loading-container
       [:div.loading-spinner]
       [:p "Loading..."]]

      ;; Show login if not logged in
      (not logged-in?)
      [login-view]

      ;; The pilot: the lessons in sequence
      (= mode :lessons)
      [lessons-app-content]

      ;; Year 1: the Guided Year
      (= mode :guided)
      [guided-app-content]

      ;; Year 2: the autonomous simulation
      (= mode :simulation)
      [simulation-app-content]

      ;; Mode not yet resolved — fetch-guided-state! routes to year1/year2
      ;; after login. (Standalone practice mode is retired; the Guided
      ;; Year replaced it. practice-app-content is kept for reference.)
      :else
      [:div.loading-container
       [:div.loading-spinner]
       [:p "Loading your business year..."]])]))
