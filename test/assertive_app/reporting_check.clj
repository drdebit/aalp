(ns assertive-app.reporting-check
  "The fourth oracle: the Reporting lesson's figures over Harbor Line's
   year, and what the grader says about a few compositions. Run after
   anything that touches readings, costs or reporting.clj:

     DATOMIC_DB_PASSWORD=dummy clojure -M:test -e \\
       \"(require 'assertive-app.reporting-check) (assertive-app.reporting-check/report)\""
  (:require [assertive-app.reporting :as r]
            [assertive-app.balance-conformance :as bc]
            [assertive-app.capstone :as cap]
            [assertive-app.readings]
            [assertive-engine.compute.fulfillment :as ful]
            [assertive-engine.store.protocol :as store]))

(defn- chips [& kvs] (mapv (fn [[k v]] {:kind k :value v}) (partition 2 kvs)))

(def ^:private expected
  "LESSON-REPORTING-DESIGN.org: accrual 2,160 / 1,180; cash 2,110 / 640."
  {:accrual-revenue 2160 :cash-revenue 2110 :accrual-cogs 1180 :cash-cogs 640
   ;; Goods in at cost 800 + 750 + 600 = 2,150. Goods out at cost to date
   ;; is 2026's sales, 1,180, plus Sale-000's 50 shirts at $4, plus the 10
   ;; shirts returned to TextileDirect at $4 = 1,420. Their difference,
   ;; 730, is what the batch-by-batch valuation says is on the shelf.
   :goods-received 2150 :goods-out-to-date 1420})

(defn- check [label ok?]
  (println (if ok? "  ok   " "  FAIL ") label)
  ok?)

(defn report []
  (println "Harbor Line Shirts, 2026:")
  (let [figures (every? identity
                        (for [[k want] expected
                              :let [have (r/report-figure :harbor-line k)]]
                          (check (str (name k) " = " have) (and have (== have want)))))
        g (fn [task c] (r/grade-composition :harbor-line task c))
        cases
        [(check "a paid-for include equals the unpaid exclude (by extension)"
                (:correct? (g :cash-cogs {:includes (chips "when" "period" "batch" "paid" "flow" "goods-out" "party" "customer")
                                          :calc {:total "goods-cost"}})))
         (check "money in for accrual revenue names the credit sales it misses"
                (let [{:keys [correct? messages]} (g :accrual-revenue {:includes (chips "flow" "money-in" "party" "customer" "when" "period")
                                                                        :calc {:total "money-in"}})]
                  (and (not correct?) (some #(re-find #"Sale-004 belongs" %) messages))))
         (check "no period names last year's sale"
                (let [{:keys [correct? messages]} (g :accrual-revenue {:includes (chips "flow" "goods-out" "party" "customer")
                                                                        :calc {:total "consideration"}})]
                  (and (not correct?) (some #(re-find #"Sale-000 is in your report" %) messages))))
         (check "right events, wrong total"
                (let [{:keys [correct? messages]} (g :accrual-cogs {:includes (chips "flow" "goods-out" "party" "customer" "when" "period")
                                                                     :calc {:total "consideration"}})]
                  (and (not correct?) (some #(re-find #"collects the right events" %) messages))))
         (check "nothing to collect by"
                (not (:correct? (g :accrual-cogs {:includes [] :calc {}}))))
         (check "the company's two reports are in the record"
                (= ["Report-accrual-revenue" "Report-cash-revenue"] (mapv :id (r/company-reports :harbor-line))))
         (check "ending inventory agrees with the batch-by-batch valuation"
                (let [diff (- (r/report-figure :harbor-line :goods-received)
                              (r/report-figure :harbor-line :goods-out-to-date))
                      on-hand (reduce + 0M (vals (bc/valued-on-hand (:events (get r/records :harbor-line)))))]
                  (println "       difference" diff " on hand" on-hand)
                  (== diff on-hand)))
         (check "ending inventory the wrong way round is told so"
                (let [{:keys [correct? messages]} (r/grade-difference :ending-inventory [:goods-out-to-date :goods-received])]
                  (and (not correct?) (some #(re-find #"comes first" %) messages))))
         (check "ending inventory built right"
                (:correct? (r/grade-difference :ending-inventory [:goods-received :goods-out-to-date])))
         ;; The hidden record separates the fragile routes.
         (check "hidden: the canonical reports collect what they should on Westbrook"
                (let [h (r/record-context :westbrook)
                      got (into {} (for [k [:accrual-revenue :cash-revenue :accrual-cogs :cash-cogs :goods-received :goods-out-to-date]]
                                     [k (:collected (r/collect h (get r/canonical k)))]))
                      want {:accrual-revenue ["Sale-A" "Sale-B" "Sale-C"]
                            :cash-revenue ["Collect-B" "Sale-A" "Sale-C"]
                            :accrual-cogs ["Sale-A" "Sale-B" "Sale-C"]
                            :cash-cogs ["Sale-A" "Sale-B"]
                            :goods-received ["Shirts-A" "Shirts-B" "Shirts-C"]
                            :goods-out-to-date ["Return-001" "Sale-A" "Sale-B" "Sale-C"]}]
                  (when (not= got want) (println "       got" got))
                  (= got want)))
         ;; Harbor Line's own return and loan catch a report that takes
         ;; in every event going the right way, on the record the student
         ;; sees, naming the event. The return is goods out that keep no
         ;; expectation to sell them (2026-12-03).
         (check "cost of goods sold without the expectation names the return"
                (let [{:keys [correct? messages]} (g :accrual-cogs {:includes (chips "flow" "goods-out" "when" "period") :calc {:total "goods-cost"}})]
                  (println "      " (pr-str messages))
                  (and (not correct?) (some #(re-find #"Return-001 is in your report.*fulfills no expectation" %) messages))))
         (check "cash revenue without the customer names the loan"
                (let [{:keys [correct? messages]} (g :cash-revenue {:includes (chips "flow" "money-in" "when" "period") :calc {:total "money-in"}})]
                  (and (not correct?) (some #(re-find #"Loan-001 is in your report" %) messages))))
         ;; Over a year without them, the hidden record has to catch it,
         ;; telling its event as a story.
         (check "hidden: a year without the return falls to Westbrook's story"
                (let [ctx (-> (r/record-context :harbor-line)
                              (dissoc :store)
                              (update :events (fn [es] (vec (remove #(#{"Return-001" "Loan-001"} (:has-identifier %)) es)))))
                      {:keys [correct? messages]} (r/grade :accrual-cogs {:includes (chips "flow" "goods-out" "when" "period") :calc {:total "goods-cost"}} ctx)]
                  (println "      " (pr-str messages))
                  (and (not correct?) (some #(re-find #"back to its supplier" %) messages)
                       (some #(re-find #"^Which events\?" %) messages))))
         (check "hidden: the well-made report still passes"
                (:correct? (g :accrual-cogs {:includes (chips "flow" "goods-out" "keeps" "expectation" "when" "period") :calc {:total "goods-cost"}})))
         ;; Until a record holds goods sold to a customer that the
         ;; business never expected to sell (equipment), asking for the
         ;; customer collects the same events and still passes.
         (check "cost of goods sold by the customer still passes on these records"
                (:correct? (g :accrual-cogs {:includes (chips "flow" "goods-out" "party" "customer" "when" "period") :calc {:total "goods-cost"}})))
         (check "a sale says which expectation it keeps, and a return says none"
                (let [says (into {} (map (juxt :id :says)) (map r/event-summary (:events (r/visible-record :harbor-line))))]
                  (and (re-find #"fulfills the expectation made in Shirts-001" (says "Sale-001"))
                       (re-find #"allows: providing these for money, up to 200; expects: to provide them for \$9 each" (says "Shirts-001"))
                       (not (re-find #"expectation" (says "Return-001"))))))
         (check "goods out with the customer still in names the return"
                (let [{:keys [correct? messages]} (g :goods-out-to-date {:includes (chips "flow" "goods-out" "party" "customer" "when" "to-date") :calc {:total "goods-cost"}})]
                  (println "      " (pr-str messages))
                  (and (not correct?) (some #(re-find #"Return-001 belongs" %) messages))))
         (check "goods received with the supplier condition still passes"
                (:correct? (g :goods-received {:includes (chips "flow" "goods-in" "party" "supplier" "when" "to-date") :calc {:total "goods-received-cost"}})))
         ;; A stock is a capacity: what each batch still allows, at its
         ;; cost, is what is on hand -- the same figure the two to-date
         ;; reports come to, read off the allowances instead.
         (check "what the stocks still allow, at cost, is ending inventory"
                (let [evs    (:events (r/visible-record :harbor-line))
                      by-id  (into {} (map (juxt :has-identifier identity)) evs)
                      stocks (assertive-app.chain/stocks evs)
                      cost   (fn [{:keys [event allowed open]}]
                               (let [e (by-id event)
                                     paid (or (get-in e [:provides :quantity]) (get-in e [:requires :quantity]))]
                                 (* open (/ paid allowed))))]
                  (println "      " (pr-str (map #(select-keys % [:event :allowed :out :kept :open :each]) stocks)))
                  (and (= 3 (count stocks))
                       (= 730 (long (reduce + (map cost stocks))))
                       ;; the return used the stock, kept no expectation,
                       ;; and took its ten out of what was expected
                       (= [120 110 10 190] ((juxt :out :kept :withdrawn :expected) (first stocks))))))
         ;; The engine says the same of the full form: how far each
         ;; expectation is kept is a report over the record, a return
         ;; withdraws from it, and a sale's goods are allowed by the stock.
         (check "the engine reports each expectation kept in part, less what was returned"
                (let [store (:store (r/record-context :harbor-line))
                      sts   (into {} (map (juxt :target-event-id #(select-keys % [:status :expected :kept :withdrawn :remaining])))
                                  (ful/all-expectations-status store))
                      sale  (store/get-event store "Sale-001")]
                  (println "      " (pr-str (select-keys sts ["Shirts-001/expects" "Shirts-002/expects" "Shirts-003/expects"])))
                  (and (= {:status :partial :expected 200 :kept 110 :withdrawn 10 :remaining 80} (sts "Shirts-001/expects"))
                       (= {:status :partial :expected 150 :kept 80 :withdrawn 0 :remaining 70} (sts "Shirts-002/expects"))
                       (= {:status :partial :expected 100 :kept 90 :withdrawn 0 :remaining 10} (sts "Shirts-003/expects"))
                       (= "Shirts-001/allows"
                          (some #(when (= :provides (:type %)) (:target-event %)) (:assertions sale))))))
         ;; The capstone's year reports through the same compositions.
         ;; Its sales name a batch and nothing more, so the record makes
         ;; the link; on 2026-12-03 these three collected nothing for a
         ;; day because no oracle looked.
         (check "the capstone's right books come to their figures"
                (let [fig (fn [k] (some-> (:figure (r/collect cap/correct-context (get r/canonical k))) double Math/round))
                      got (into {} (map (juxt identity fig)) [:accrual-revenue :cash-revenue :accrual-cogs :cash-cogs])]
                  (println "      " (pr-str got))
                  (= got {:accrual-revenue 2870 :cash-revenue 2350 :accrual-cogs 1420 :cash-cogs 940})))
         ;; Where no expectation was written, the chip speaks of the
         ;; ability to provide the goods instead (Matt, 2026-12-03).
         (check "the capstone's sales fulfill the forecast their lot made; without forecasts the stock allows them"
                (let [rs    (assertive-app.readings/readings-of cap/correct-books)
                      says  (into {} (map (juxt :has-identifier :fulfills)) cap/correct-books)
                      bare  (mapv #(cond-> (dissoc % :fulfills) (:allows %) (dissoc :expects))
                                  (into (vec cap/opening) (map (fn [t] (assoc (:answer t) :has-identifier (:id t))) cap/transactions)))
                      brs   (assertive-app.readings/readings-of bare)]
                  (println "      " (pr-str (select-keys says ["Sale-P" "T03" "T05" "T09" "T10"])))
                  (and (= "Lot-A/expects" (get-in says ["T03" :event]) (get-in says ["Sale-P" :event]) (get-in says ["T09" :event]))
                       (= "T02/expects" (get-in says ["T05" :event]))
                       (= "T08/expects" (get-in says ["T10" :event]))
                       (not-any? :uses-stock (vals rs))
                       (= {"Sale-P" "Lot-A" "T03" "Lot-A" "T05" "T02" "T09" "Lot-A" "T10" "T08"}
                          (into {} (keep (fn [[id r]] (when (:uses-stock r) [id (:uses-stock r)]))) brs))
                       (every? (fn [[_ r]] (or (not (:uses-stock r)) (:keeps-expectation r))) brs)
                       (some #(re-find #"providing these is allowed by Lot-A" (:says %)) (r/event-summaries bare))
                       (not-any? :uses-stock (vals (assertive-app.readings/readings-of (:events (r/visible-record :harbor-line))))))))
         (check "the capstone judges a purchase's forecast, which changes no account"
                (let [ans (:answer (first (filter #(= "T02" (:id %)) cap/transactions)))]
                  (and (:matches? (cap/judge "T02" ans))
                       (not (:matches? (cap/judge "T02" (dissoc ans :expects))))
                       (not (:matches? (cap/judge "T02" (assoc-in ans [:expects :receives :each] 9))))
                       (:matches? (cap/judge "T02" (assoc-in ans [:expects :receives :each] "9.5")))
                       (every? #(:matches? (cap/judge (:id %) (:answer %))) cap/transactions)
                       ;; a sale that states the forecast it fulfills is
                       ;; still the same sale, cash or credit
                       (every? (fn [[id x]]
                                 (let [a (assoc (:answer (first (filter #(= id (:id %)) cap/transactions)))
                                                :fulfills {:action "expects" :event x})
                                       r (#'cap/classify (first (filter #(= id (:id %)) cap/transactions)) a
                                                         (#'cap/correct-books-upto id))]
                                   (and (:matches? (cap/judge id a))
                                        (= :correct (get-in r [:feedback :status])))))
                               {"T03" "Lot-A/expects" "T05" "T02/expects"}))))
         (check "hidden records cannot be previewed"
                (nil? (r/preview :westbrook (get r/canonical :accrual-cogs))))]]
    (println (if (and figures (every? identity cases)) "ALL AGREE" "DISAGREEMENTS -- see above"))
    :done))
