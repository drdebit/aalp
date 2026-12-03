(ns assertive-app.readings
  "What the record says about each event, attached for reports to collect
   and total by.

   The engine stores and matches readings; it does not compute them. These
   are AALP's readings of AALP's record -- the same ones the derivation
   makes when it names an account -- computed once, as a record loads, and
   carried on each event:

     :counterparty-role  who the other party is to the business:
                         :customer, :supplier, :owner, :lender, :borrower.
                         Read from what the event does, and from the
                         promise it makes or keeps -- never from a name.
     :makes / :keeps     the kind of promise the event makes, or keeps
     :uses-stock         on a sale that names no expectation: the batch
                         whose ability to provide the goods it uses
     :keeps-expectation  on an event that provides goods: whether it
                         keeps an expectation to provide them, made when
                         they were bought or made. A sale does; a return
                         to a supplier does not.
     :consideration      money received or promised for goods provided
     :goods-cost         what the goods provided cost, priced from the
                         batch named, as the derivation prices a sale
     :goods-received-cost what the goods received cost: the money
                         provided for them, or promised
     :batch-paid         whether the batch those goods came out of had
                         been paid for by the end of the record: bought
                         for cash, or bought on credit with the payable
                         kept since. A printed batch is paid for when
                         everything it consumed was.

   A reading the record cannot make is left off, rather than guessed."
  (:require [assertive-app.chain :as chain]
            [assertive-app.cost-basis :as cost]
            [assertive-app.je-derive :as jd]))

(defn- id-of [e] (some-> (:has-identifier e) name))

(defn- flows [v] (cond (nil? v) [] (sequential? v) v :else [v]))

(defn- unit-of [flow] (some-> (:unit flow) name))

(defn- money
  "The money in a flow, when it is money."
  [flow]
  (when (= "monetary-unit" (unit-of flow))
    (let [q (:quantity flow)]
      (cond (number? q) q
            (string? q) (try (Double/parseDouble q) (catch Exception _ nil))))))

(defn- goods-out? [e] (some #(= "physical-unit" (unit-of %)) (flows (:provides e))))
(defn- goods-in? [e]
  (some #(#{"physical-unit" "service-unit" "intellectual-property"} (unit-of %)) (flows (:receives e))))
(defn- ownership? [e]
  (some #(= "ownership-units" (unit-of %)) (concat (flows (:provides e)) (flows (:receives e)))))
(defn- money-out [e] (reduce + 0 (keep money (flows (:provides e)))))
(defn- money-in [e] (reduce + 0 (keep money (flows (:receives e)))))

(defn- kept-event [e by-id]
  (some-> (chain/kept-promise e) chain/promise-event-id by-id))

(defn- role-by-promise [kind]
  (case kind
    (:receivable :advance) :customer
    (:payable :prepaid)    :supplier
    :borrowing             :lender
    :lending               :borrower
    :declared              :owner
    nil))

(defn- return-to-supplier?
  "Goods going back to the party that supplied the batch they came out
   of: a purchase return, not a sale."
  [e by-id]
  (let [cp (get-in e [:has-counterparty :name])]
    (boolean
      (and cp
           (some (fn [f]
                   (when-let [b (some-> (:from-event f) name by-id)]
                     (= cp (get-in b [:has-counterparty :name]))))
                 (flows (:provides e)))))))

(defn- says-it-keeps?
  "The event names an expectation to provide goods, and keeps it."
  [e by-id]
  (boolean
    (when-let [x (some-> (chain/kept-expectation e) chain/expectation-event-id by-id)]
      (= "provides" (some-> (get-in x [:expects :action]) name)))))

(defn- stock-used
  "Where the event names no expectation, the record makes the link
   (Matt, 2026-12-03): the goods came out of a batch held to be sold --
   its event allows providing them, or an older one expects to -- and
   went to someone other than the batch's supplier, in an event that
   does not itself withdraw them from what was expected. A student's
   sale names its batch and nothing more. -> the batch's id, or nil."
  [e by-id]
  (when (and (:has-counterparty e)
             (not (:modifies e))
             (not (return-to-supplier? e by-id)))
    (some (fn [f]
            (when-let [b (some-> (:from-event f) name by-id)]
              (when (or (= :sellable (second (chain/stock-role b)))
                        (= "provides" (some-> (get-in b [:expects :action]) name)))
                (id-of b))))
          (flows (:provides e)))))

(defn- keeps-expectation?
  "Does this event provide goods and keep an expectation to provide
   them -- one the record holds, made when the goods were bought or made
   to be sold? That is a sale in the ordinary course: what the business
   said it expected to do with these goods, done. Where no expectation
   was written, using the ability to provide them that holding the
   stock gave stands for it."
  [e by-id]
  (boolean
    (and (goods-out? e)
         (or (says-it-keeps? e by-id) (stock-used e by-id)))))

(defn- counterparty-role
  [e makes keeps by-id]
  (when (:has-counterparty e)
    (or (role-by-promise keeps)
        (role-by-promise makes)
        (cond
          (ownership? e) :owner
          ;; Whoever takes goods the business expected to sell is a
          ;; customer: the record's reading of "an output of the
          ;; entity's ordinary activities" (ASC 606-10-20).
          (keeps-expectation? e by-id) :customer
          ;; Records whose sales do not yet name the expectation they
          ;; keep (the lessons, the capstone) are still read by
          ;; direction, with a return told apart by its supplier.
          (and (goods-out? e) (return-to-supplier? e by-id)) :supplier
          (goods-out? e) :customer
          (goods-in? e)  :supplier
          ;; Money one way and nothing else: the owner's investment or
          ;; draw, as the derivation reads it.
          (and (pos? (money-in e)) (not (:provides e))) :owner
          (and (pos? (money-out e)) (not (:receives e))
               (not-any? e [:is-required-by :is-allowed-by :is-protected-by])) :owner))))

(defn- consideration
  "Money received, or promised to be received, for goods provided."
  [e]
  (when (goods-out? e)
    (let [promised (when (= "receives" (some-> (get-in e [:requires :action]) name))
                     (money (:requires e)))
          total (+ (money-in e) (or promised 0))]
      (when (pos? total) total))))

(defn- physical-in? [e] (some #(= "physical-unit" (unit-of %)) (flows (:receives e))))

(defn- goods-received-cost
  "What the goods received cost: the money provided for them, or
   promised for them. The mirror of consideration."
  [e]
  (when (physical-in? e)
    (let [promised (when (= "provides" (some-> (get-in e [:requires :action]) name))
                     (money (:requires e)))
          total (+ (money-out e) (or promised 0))]
      (when (pos? total) total))))

(defn- goods-cost
  "The cost of the goods provided, as the derivation prices it: from the
   batch named, against the record as it stood."
  [e events basis]
  (when (goods-out? e)
    (let [lines (:lines (jd/derive-je e {} {:events events :cost-basis basis}))
          cogs  (keep #(when (= "Cost of Goods Sold" (:account %)) (:amount %)) lines)]
      (when (and (seq cogs) (every? number? cogs))
        (reduce + cogs)))))

(defn- batch-paid?
  "Had the batch these goods came out of been paid for by the end of the
   record? Bought for cash, or on credit with the payable kept since; a
   batch the business made is paid for when everything it consumed was."
  ([batch-id by-id kept-ids] (batch-paid? batch-id by-id kept-ids #{}))
  ([batch-id by-id kept-ids seen]
   (when-let [b (by-id batch-id)]
     (when-not (contains? seen batch-id)
       (cond
         (seq (flows (:creates b)))
         (let [inputs (keep #(some-> (:from-event %) name) (flows (:consumes b)))]
           (and (seq inputs)
                (every? #(batch-paid? % by-id kept-ids (conj seen batch-id)) inputs)))
         (= :payable (chain/promise-kind-of b)) (contains? kept-ids batch-id)
         (pos? (money-out b)) true
         :else false)))))

(defn readings-of
  "Readings for every event in a record, keyed by event id. `events` are
   the record's assertion maps, each with a :has-identifier, in date
   order."
  [events]
  (let [by-id    (into {} (keep (fn [e] (when-let [i (id-of e)] [i e]))) events)
        kept-ids (into #{} (keep #(some-> (chain/kept-promise %) chain/promise-event-id)) events)
        basis    (cost/cost-basis events)]
    (into {}
          (for [e events
                :let [id    (id-of e)
                      makes (chain/promise-kind-of e)
                      keeps (some-> (kept-event e by-id) chain/promise-kind-of)
                      batch (some #(some-> (:from-event %) name) (flows (:provides e)))
                      r (cond-> {}
                          makes (assoc :makes makes)
                          keeps (assoc :keeps keeps)
                          (counterparty-role e makes keeps by-id)
                          (assoc :counterparty-role (counterparty-role e makes keeps by-id))
                          (goods-out? e) (assoc :keeps-expectation (keeps-expectation? e by-id))
                          (and (goods-out? e) (not (says-it-keeps? e by-id)) (stock-used e by-id))
                          (assoc :uses-stock (stock-used e by-id))
                          (consideration e) (assoc :consideration (consideration e))
                          (goods-cost e events basis) (assoc :goods-cost (goods-cost e events basis))
                          (goods-received-cost e) (assoc :goods-received-cost (goods-received-cost e))
                          batch (assoc :batch-paid (boolean (batch-paid? batch by-id kept-ids))))]
                :when id]
            [id r]))))
