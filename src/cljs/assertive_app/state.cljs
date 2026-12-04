(ns assertive-app.state
  "Global application state management using Reagent atoms."
  (:require [reagent.core :as r]))

;; Application state
(defonce app-state
  (r/atom
   {;; Authentication
    :user nil              ; User map: {:id, :email}
    :session-token nil     ; UUID string for API auth
    :logged-in? false
    :login-error nil

    ;; Progress tracking
    :progress nil          ; {:current-level, :unlocked-levels, :level-stats}

    ;; Problem state
    :current-problem nil
    :available-assertions {}
    :selected-assertions {}  ; Map to store parameters
    :selection-order []      ; The codes in the order the student added them
    :feedback nil
    :current-level 0
    :problem-type "forward"  ; "forward", "reverse", or "construct"
    :unlocked-levels #{0 1 2 3 4 5 6 7 8}  ;; All levels unlocked for testing
    :loading? false
    :error nil

    ;; Journal entry construction fields
    :je-debit-account nil
    :je-credit-account nil
    :je-amount nil

    ;; Tutorial quiz gating
    :completed-tutorials #{}
    :tutorial-quiz {:active? false
                    :level nil
                    :phase :reading  ;; :reading -> :quiz -> :results -> :retry (loops)
                    :section-index 0
                    :quiz-answers {}
                    :quiz-results nil
                    :missed-questions []
                    :retry-round false
                    :review-only? false}

    ;; App mode: :practice or :simulation
    :app-mode :practice

    ;; Business Simulation state
    :simulation {:business-state nil      ; Current business state
                 :pending-transaction nil  ; Transaction awaiting classification
                 :available-actions []     ; Actions user can take
                 :ledger []                ; Completed transactions
                 :user-level 0}}))

;; State accessors
(defn current-problem []
  (:current-problem @app-state))

(defn available-assertions []
  (:available-assertions @app-state))

(defn selected-assertions []
  (:selected-assertions @app-state))

(defn feedback []
  (:feedback @app-state))

(defn current-level []
  (:current-level @app-state))

(defn problem-type []
  (:problem-type @app-state))

;; State mutators
(defn set-current-problem! [problem]
  ;; A new problem arrived: whatever failed before is behind us.
  (swap! app-state assoc :current-problem problem)
  (when problem (swap! app-state dissoc :server-error))
  ;; The drill remembers which patterns this round has served.
  (when (and problem (get-in @app-state [:drill :active?]))
    (swap! app-state update-in [:drill :served] (fnil conj []) (:template problem))))

;; Peek and explore were the same idea behind two switches: derive what
;; these assertions produce, on request. Derivation is continuous now, so
;; there is nothing to ask for and nothing to toggle. `set-je-peek!` is
;; kept as a no-op only because api.cljs clears it on problem load.
(defn je-peek? [] false)
(defn set-je-peek! [_] nil)

(defn set-available-assertions! [assertions]
  (swap! app-state assoc :available-assertions assertions))

(defn vocabulary
  "Every assertion in the vocabulary with its level, unfiltered by what
   the student has unlocked. Only the orientation uses this; the
   sentence builder must keep using available-assertions."
  []
  (:vocabulary @app-state))

(defn set-vocabulary! [v]
  (swap! app-state assoc :vocabulary v))

(defn selection-order
  "The assertions in the order they were added. The sentence's panes
   (expects, requires, allows...) are shown in this order, so a pane a
   student just added appears at the bottom, under the one they added
   before, and never above something already there."
  []
  (:selection-order @app-state))

(defn toggle-assertion! [assertion-code]
  (let [code (keyword assertion-code)]
    (swap! app-state update :pattern-sources dissoc code)
    (swap! app-state
           (fn [st]
             (if (contains? (:selected-assertions st) code)
               (-> st
                   (update :selected-assertions dissoc code)
                   (update :selection-order (fn [o] (vec (remove #{code} o)))))
               (-> st
                   (assoc-in [:selected-assertions code] {})
                   (update :selection-order (fnil conj []) code)))))))

;; Where an assertion's values were repeated from. An assertion added to
;; a purchase of something the record has bought before arrives filled in
;; as it was said last time -- the system assuming the pattern recurs --
;; and the sentence says so, so a student can see it is a default to keep
;; or change, not a fact they supplied. Kept beside the selection rather
;; than in it: it is about how the values got there, and the grader and
;; the ledger have no use for it.
(defn pattern-source [assertion-code]
  (get-in @app-state [:pattern-sources (keyword assertion-code)]))

(defn set-pattern-source! [assertion-code source]
  (swap! app-state assoc-in [:pattern-sources (keyword assertion-code)] source))

(defn update-assertion-parameter! [assertion-code param-key param-value]
  (swap! app-state assoc-in [:selected-assertions (keyword assertion-code) param-key] param-value))

;; ==================== Walkthrough ====================
;; Position in the episode sequence. The walkthrough teaches; the drill
;; still certifies, so nothing here records mastery -- it only tracks
;; where the student has got to.

(defn walkthrough [] (:walkthrough @app-state))
(defn walkthrough-active? [] (some? (:walkthrough @app-state)))

(defn start-walkthrough!
  ([] (start-walkthrough! 0))
  ([episode-idx]
   ;; Starting over starts the business over. Without clearing the chain a
   ;; student who restarts accumulates a second printer and a second pile
   ;; of shirts, and the costs quietly drift.
   (swap! app-state assoc
          :walkthrough {:episode episode-idx :step 0}
          :walkthrough-events []
          :selected-assertions {}
          :selection-order [])))

(defn end-walkthrough! []
  (swap! app-state dissoc :walkthrough :walkthrough-events))

(defn walkthrough-events
  "The events the student has completed earlier in the walkthrough.

   Episodes build on each other -- blank shirts are inventory because of
   what was said about the printer two episodes ago -- so the derivation
   needs the chain. The walkthrough is teaching, not recording, so these
   are carried here and sent with each derivation rather than written to
   the student's books."
  []
  (vec (:walkthrough-events @app-state)))

(defn remember-walkthrough-event!
  "Keep the assertions just completed, so later episodes can see them.
   The event gets an identifier -- the episode's -- so a later event can
   point at it: the shirts sold are the ones printed on the 5th."
  [assertions episode-id]
  (when (seq assertions)
    (swap! app-state update :walkthrough-events (fnil conj [])
           (assoc assertions :has-identifier (name episode-id)))))

(defn advance-step! [step-count episode-count]
  (swap! app-state update :walkthrough
         (fn [{:keys [episode step] :as w}]
           ;; A pick belongs to the step that asked for it.
           (let [w (dissoc w :picked)]
             (cond
               (< (inc step) step-count) (assoc w :step (inc step))
               (< (inc episode) episode-count) {:episode (inc episode) :step 0}
               :else w)))))

(defn pick-walkthrough-event!
  "The student points at an event in the chain -- the one a step asked
   them to find. Kept on the walkthrough, not in the sentence: it is a
   reading of the chain, not an assertion about today."
  [event-id]
  (swap! app-state assoc-in [:walkthrough :picked] event-id))

(defn walkthrough-palette
  "Assertions the student may add right now, or nil for no restriction.
   Concepts arrive when the business needs them, not all at once."
  []
  (:palette @app-state))

(defn set-walkthrough-palette! [palette]
  (swap! app-state assoc :palette palette))

;; ---- Flows that may hold more than one thing ----------------------
;; A transformation consumes more than one thing: printing a shirt takes
;; a blank shirt AND ink. The research model writes `consumes` as a list
;; for that reason. A single map is the one-element case, so these read
;; either shape and write the shape that fits.

(defn flows
  "The flows under an assertion, always as a vector."
  [code]
  (let [v (get (selected-assertions) (keyword code))]
    (cond (nil? v) [] (sequential? v) (vec v) (map? v) [v] :else [])))

(defn update-flow-parameter!
  "Set one parameter on the nth flow of an assertion."
  [code idx param-key value]
  (let [code (keyword code)
        cur  (flows code)
        next (assoc-in (vec cur) [idx param-key] value)]
    (swap! app-state assoc-in [:selected-assertions code]
           (if (= 1 (count next)) (first next) next))))

(defn add-flow!
  "Add another thing to this assertion -- a second material consumed, say."
  [code]
  (let [code (keyword code)
        cur  (flows code)]
    (swap! app-state assoc-in [:selected-assertions code]
           (conj (vec cur) {}))))

(defn remove-flow!
  [code idx]
  (let [code (keyword code)
        next (vec (keep-indexed (fn [i f] (when (not= i idx) f)) (flows code)))]
    (swap! app-state assoc-in [:selected-assertions code]
           (cond (empty? next) {} (= 1 (count next)) (first next) :else next))))

(defn clear-selections! []
  (swap! app-state (fn [st]
                     (-> st
                         (assoc :selected-assertions {} :pattern-sources {} :selection-order [])
                         (dissoc :capacity-auto)
                         ;; A calculation belongs to the problem it was done
                         ;; for; its inputs and result do not carry over.
                         (assoc-in [:calculation :inputs] {})
                         (assoc-in [:calculation :result] nil)))))

(defn set-selected-assertions!
  "Replace the whole selection map (used by the drill's worked example
   to fill the sentence builder with the canonical assertions)."
  [assertions]
  (swap! app-state #(-> %
                        (assoc :selected-assertions (or assertions {}) :pattern-sources {} :selection-order [])
                        (dissoc :capacity-auto))))

;; ==================== Capacity, found for the student ====================
;; A production says what it used up and what it made; the record already
;; holds the event whose `allows` names that same transformation -- the
;; printer bought to turn blank shirts and ink into printed ones. When the
;; two match, the builder adds `is-allowed-by` that event itself and says
;; so. The student is reminded where the capacity came from, and meets the
;; assertion that later lessons (is-allowed-by a law, is-required-by one)
;; ask them to state. Matt, 2026-10-07.
;;
;; Once per problem: a student who removes it is not overruled.

(defn capacity-auto
  "The event this problem's `is-allowed-by` was filled in from, or nil."
  []
  (:capacity-auto @app-state))

(defn- record-events [st]
  (if (:walkthrough st)
    (vec (:walkthrough-events st))
    (:prior-events (:current-problem st))))

(defn- flows-of [v]
  (cond (nil? v) [] (sequential? v) v (map? v) [v] :else []))

(defn- items-of [v]
  (set (keep #(some-> (:physical-item %) not-empty) (flows-of v))))

(defn- allowing-events
  "The record's events whose `allows` covers what this selection consumes
   and creates: the same output, and inputs they name. A printer allows
   printed shirts of any design; a design allows only its own variety,
   so printing Night Owl shirts is allowed by both. -> one id, several,
   or nil."
  [st sel]
  (let [ins  (items-of (:consumes sel))
        outs (flows-of (:creates sel))
        out  (first outs)
        item (some-> (:physical-item out) not-empty)
        vty  (some-> (:variety out) not-empty)]
    (when (and (seq ins) item (= 1 (count outs)))
      (let [ids (vec (keep (fn [ev]
                             (let [al     (:allows ev)
                                   can-in (set (or (seq (:consumes-items al))
                                                   (some-> (:consumes-item al) vector)))
                                   makes  (some-> (:creates-variety al) not-empty)]
                               (when (and (:has-identifier ev)
                                          (= item (:creates-item al))
                                          (every? can-in ins)
                                          (or (nil? makes) (= makes vty)))
                                 (:has-identifier ev))))
                           (record-events st)))]
        (case (count ids) 0 nil 1 (first ids) ids)))))

(defn- resolve-capacity [st]
  (let [sel (:selected-assertions st)]
    (if (or (contains? st :capacity-auto)
            (contains? sel :is-allowed-by))
      st
      (if-let [id (allowing-events st sel)]
        (-> st
            (assoc-in [:selected-assertions :is-allowed-by] {:capacity id})
            (update :selection-order (fnil conj []) :is-allowed-by)
            (assoc :capacity-auto id))
        st))))

(add-watch app-state ::capacity
           (fn [_ _ old new]
             (when (not= (:selected-assertions old) (:selected-assertions new))
               (let [resolved (resolve-capacity new)]
                 (when-not (identical? resolved new)
                   (reset! app-state resolved))))))

;; ==================== Time-on-task ====================
;; Every attempt carries raw serve-to-submit seconds (instrumentation
;; for the pilot study). The stamp is set whenever a problem, guided
;; day, or pending simulation transaction is put in front of the
;; student, and reset on each submission so retry attempts measure
;; from the previous feedback, not the original serve.

(defn stamp-problem-served! []
  (swap! app-state assoc :problem-served-at (js/Date.now)))

(defn seconds-since-served
  "Raw seconds since the current problem was served (nil if unstamped).
   Deliberately uncapped — idle-time outliers are filtered at analysis."
  []
  (when-let [t (:problem-served-at @app-state)]
    (/ (- (js/Date.now) t) 1000)))

(defn set-feedback! [feedback]
  (swap! app-state assoc :feedback feedback))

(defn clear-feedback! []
  (swap! app-state assoc
         :feedback nil
         ;; The derived JE accompanies feedback; clear them together.
         :je-derive {:result nil :explore? false :highlight #{}}))

(defn set-loading! [loading?]
  (swap! app-state assoc :loading? loading?))

(defn set-error! [error]
  (swap! app-state assoc :error error))

;; Journal entry construction mutators
(defn set-je-debit-account! [account]
  (swap! app-state assoc :je-debit-account account))

(defn set-je-credit-account! [account]
  (swap! app-state assoc :je-credit-account account))

(defn set-je-amount! [amount]
  (swap! app-state assoc :je-amount amount))

(defn clear-je-fields! []
  (swap! app-state assoc
         :je-debit-account nil
         :je-credit-account nil
         :je-amount nil))

(defn get-constructed-je []
  {:debit-account (:je-debit-account @app-state)
   :credit-account (:je-credit-account @app-state)
   :amount (:je-amount @app-state)})

;; ==================== Authentication ====================

(defn user []
  (:user @app-state))

(defn session-token []
  (:session-token @app-state))

(defn logged-in? []
  (:logged-in? @app-state))

(defn login-error []
  (:login-error @app-state))

;; A request the student could not act on has failed. Shown until the
;; next request succeeds or the student dismisses it -- never silent.
(defn server-error []
  (:server-error @app-state))

(defn set-server-error! [message]
  (swap! app-state assoc :server-error message))

(defn clear-server-error! []
  (swap! app-state dissoc :server-error))

(defn progress []
  (:progress @app-state))

(defn unlocked-levels []
  (:unlocked-levels @app-state))

(defn set-user!
  "Set user info after successful login. Updates all auth-related state."
  [user-data]
  (let [unlocked (set (:unlocked-levels user-data [0]))
        completed (set (:completed-tutorials user-data []))]
    (swap! app-state assoc
           :user {:id (:user-id user-data)
                  :email (:email user-data)}
           :session-token (:session-token user-data)
           :logged-in? true
           :login-error nil
           :current-level (:current-level user-data 0)
           :unlocked-levels unlocked
           :completed-tutorials completed
           :welcomed? (boolean (:welcomed? user-data))
           :flow (:flow user-data)
           :progress {:current-level (:current-level user-data 0)
                      :unlocked-levels (vec unlocked)
                      :level-stats (:level-stats user-data {})
                      :demonstrated (:demonstrated user-data [])})))

(defn set-login-error! [error]
  (swap! app-state assoc :login-error error))

(defn clear-login-error! []
  (swap! app-state assoc :login-error nil))

(defn logout!
  "Clear all auth state and reset to logged-out state."
  []
  (swap! app-state assoc
         :user nil
         :session-token nil
         :logged-in? false
         :login-error nil
         :progress nil
         :current-level 0
         :unlocked-levels #{0 1 2 3 4 5 6 7 8}))  ;; All levels unlocked for testing

(defn update-progress!
  "Update progress state from server response.
   Note: Does NOT update :current-level - that's user-controlled via the dropdown.
   The server's current-level represents the user's 'home' level, but the UI
   level should persist until the user explicitly changes it."
  [progress-data]
  (let [unlocked (set (:unlocked-levels progress-data [0]))
        completed (set (:completed-tutorials progress-data []))]
    ;; Only update progress and unlocked-levels, never change current-level
    ;; User controls their level via the dropdown
    (swap! app-state assoc
           :progress progress-data
           :unlocked-levels unlocked
           :completed-tutorials completed
           :welcomed? (boolean (:welcomed? progress-data)))))

;; ==================== The welcome page ====================
;; Shown once per account before the first lesson's gate, and reopenable
;; from the header afterward (WELCOME-PAGE.org).

(defn welcomed? [] (boolean (:welcomed? @app-state)))
(defn set-welcomed! [] (swap! app-state assoc :welcomed? true))
(defn welcome-open? [] (boolean (:welcome-open? @app-state)))
(defn open-welcome! [] (swap! app-state assoc :welcome-open? true))
(defn close-welcome! [] (swap! app-state dissoc :welcome-open?))

;; ==================== App Mode ====================

(defn app-mode []
  (:app-mode @app-state))

(defn set-app-mode! [mode]
  (swap! app-state assoc :app-mode mode))

(defn simulation-mode? []
  (= :simulation (:app-mode @app-state)))

(defn practice-mode? []
  (= :practice (:app-mode @app-state)))

(defn lessons-flow?
  "Does this deployment send students through the lessons in sequence,
   rather than the Guided Year? The server says, at login."
  []
  (= "lessons" (:flow @app-state)))

(defn set-flow! [flow]
  (swap! app-state assoc :flow flow))

(defn lessons-mode? []
  (= :lessons (:app-mode @app-state)))

;; ==================== The reporting lesson's round ====================
;; Not a drill: a short run of report tasks over one fixed company year,
;; each graded by how the report is composed. Steps, in order:
;;   :read          two revenue reports, already built, to read
;;   :accrual-cogs  cost of goods sold, composed from blank
;;   :cash-cogs     the same, changed to the tax cash basis
;;   :gross-margin  both gross margins, built from the reports
;;   :goods-received      goods received at cost to the report date, from blank
;;   :goods-out-to-date   the same date, goods out (to anyone) at cost
;;   :ending-inventory    their difference: a balance
;;   :done

(def reporting-steps [:read :accrual-cogs :cash-cogs :gross-margin
                      :goods-received :goods-out-to-date :ending-inventory :done])

(defn reporting [] (:reporting @app-state))
(defn reporting-active? [] (some? (:reporting @app-state)))

(def empty-composition
  "A report with nothing in it yet: conditions to collect by, conditions
   to leave out by, a total."
  {:includes [] :excludes [] :calc {}})

(defn start-reporting! [level]
  (swap! app-state assoc :reporting {:level level :step :read :composition empty-composition
                                     :previews {} :grades {} :margins {}}))

(defn set-reporting-record! [record]
  (swap! app-state assoc-in [:reporting :record] record))

(defn set-reporting-composition! [c]
  (swap! app-state assoc-in [:reporting :composition] c))

(defn set-reporting-preview! [key preview]
  (swap! app-state assoc-in [:reporting :previews key] preview))

(defn set-reporting-grade! [task grade]
  (swap! app-state assoc-in [:reporting :grades task] grade))

(defn set-reporting-margin! [margin slot report]
  (swap! app-state assoc-in [:reporting :margins margin slot] report))

(defn next-reporting-step! []
  (swap! app-state update :reporting
         (fn [r] (let [steps reporting-steps
                       i (.indexOf steps (:step r))]
                   (assoc r :step (get steps (inc i) :done))))))

(defn end-reporting! []
  (swap! app-state dissoc :reporting))

;; ==================== The capstone's own year ====================
;; Phases: :record (each transaction in turn, no verdicts), :review (every
;; entry, flagged where it differs; any can be revised, with feedback),
;; :report (the reports over the student's own books), :done.

(defn capstone [] (:capstone @app-state))
(defn capstone-active? [] (some? (:capstone @app-state)))

(defn start-capstone! [level]
  (swap! app-state assoc :capstone {:level level :phase :record
                                    :previews {} :grades {} :margins {} :composition empty-composition}))

(defn set-capstone-data! [data]
  (swap! app-state assoc-in [:capstone :data] data))

(defn set-capstone-phase! [phase]
  (swap! app-state assoc-in [:capstone :phase] phase))

(defn set-capstone-correcting! [tx verdict]
  (swap! app-state update :capstone assoc :correcting tx :verdict verdict))

(defn set-capstone-verdict! [verdict]
  (swap! app-state assoc-in [:capstone :verdict] verdict))

(defn set-capstone-task! [task]
  (swap! app-state update :capstone assoc :task task :composition empty-composition))

(defn set-capstone-composition! [c]
  (swap! app-state assoc-in [:capstone :composition] c))

(defn set-capstone-preview! [key preview]
  (swap! app-state assoc-in [:capstone :previews key] preview))

(defn set-capstone-grade! [task grade]
  (swap! app-state assoc-in [:capstone :grades task] grade))

(defn set-capstone-margin! [margin slot report]
  (swap! app-state assoc-in [:capstone :margins margin slot] report))

(defn end-capstone! []
  (swap! app-state dissoc :capstone))

;; ==================== Lesson check-in ====================
;; After a lesson's practice round is passed: what the student can now
;; say, then a short look back at earlier lessons. The look back informs
;; and never relocks -- a miss is reported, with the lesson to review,
;; and the student goes on regardless.

(def retention-size 3)

(defn checkin [] (:checkin @app-state))

(defn start-checkin!
  "Open the check-in for a lesson just completed, carrying the round's
   result so the summary can say it."
  [level drill]
  (swap! app-state assoc :checkin {:level level
                                   :phase :summary
                                   :drill (select-keys drill [:correct :attempted])
                                   :results []
                                   :served []}))

(defn set-checkin-summary! [summary]
  (swap! app-state assoc-in [:checkin :summary] summary))

(defn set-checkin-phase! [phase]
  (swap! app-state assoc-in [:checkin :phase] phase))

(defn retention-active? []
  (= :retention (get-in @app-state [:checkin :phase])))

(defn note-retention-served! [template-key]
  (swap! app-state update-in [:checkin :served] (fnil conj []) (name template-key)))

(defn record-retention-result!
  "One look-back answer: whether it was right, and what it was, so a miss
   can name the lesson to go back to."
  [result]
  (swap! app-state update-in [:checkin :results] (fnil conj []) result))

(defn end-checkin! []
  (swap! app-state dissoc :checkin))

(defn guided-mode? []
  (= :guided (:app-mode @app-state)))

;; ==================== Business Simulation ====================

(defn business-state []
  (get-in @app-state [:simulation :business-state]))

(defn pending-transaction []
  (get-in @app-state [:simulation :pending-transaction]))

(defn simulation-available-actions []
  (get-in @app-state [:simulation :available-actions]))

(defn ledger []
  (get-in @app-state [:simulation :ledger]))

(defn simulation-user-level []
  (get-in @app-state [:simulation :user-level]))

(defn set-simulation-state!
  "Update entire simulation state from server response."
  [sim-state]
  (swap! app-state update :simulation merge
         {:business-state (:business-state sim-state)
          :pending-transaction (:pending-transaction sim-state)
          :available-actions (:available-actions sim-state)
          :user-level (:user-level sim-state)
          ;; A sale in the books with no cost against it. Nothing new
          ;; starts, and no period closes, until it is settled.
          :costing (:costing sim-state)}))

(defn simulation-costing
  "The outstanding cost match, if the books owe one."
  []
  (get-in @app-state [:simulation :costing]))

(defn set-business-state! [state]
  (swap! app-state assoc-in [:simulation :business-state] state))

(defn set-pending-transaction! [tx]
  (swap! app-state assoc-in [:simulation :pending-transaction] tx))

(defn set-simulation-available-actions! [actions]
  (swap! app-state assoc-in [:simulation :available-actions] actions))

(defn set-ledger! [entries]
  (swap! app-state assoc-in [:simulation :ledger] entries))

(defn action-schemas []
  (get-in @app-state [:simulation :action-schemas] {}))

(defn set-action-schemas! [schemas]
  (swap! app-state assoc-in [:simulation :action-schemas] schemas))

(defn clear-pending-transaction! []
  (swap! app-state assoc-in [:simulation :pending-transaction] nil))

(defn last-completed-transaction []
  (get-in @app-state [:simulation :last-completed-transaction]))

(defn set-last-completed-transaction! [tx]
  (swap! app-state assoc-in [:simulation :last-completed-transaction] tx))

(defn clear-last-completed-transaction! []
  (swap! app-state assoc-in [:simulation :last-completed-transaction] nil))

;; Financial Statements state
(defn financial-statements []
  (get-in @app-state [:simulation :financial-statements]))

(defn set-financial-statements! [statements]
  (swap! app-state assoc-in [:simulation :financial-statements] statements))

(defn show-statements? []
  (get-in @app-state [:simulation :show-statements?] false))

(defn set-show-statements! [show?]
  (swap! app-state assoc-in [:simulation :show-statements?] show?))

(defn toggle-statements! []
  (swap! app-state update-in [:simulation :show-statements?] not))

(defn update-simulation-after-classify!
  "Update simulation state after a classify response."
  [response]
  (when (:business-state response)
    (set-business-state! (:business-state response)))
  (when (:available-actions response)
    (set-simulation-available-actions! (:available-actions response)))
  (swap! app-state assoc-in [:simulation :pending-transaction]
         (:pending-transaction response)))

(defn reset-simulation!
  "Reset simulation state to initial values."
  []
  (swap! app-state assoc :simulation
         {:business-state nil
          :pending-transaction nil
          :available-actions []
          :ledger []
          :user-level 0
          :staged-action nil
          :staged-params {}
          :last-completed-transaction nil
          :tutorial {:current-stage 1
                     :stage-successes {}
                     :tutorials-viewed #{}
                     :show-tutorial? true
                     :section-index 0}}))

;; Staged action state (for parameter entry before starting transaction)
(defn staged-action []
  (get-in @app-state [:simulation :staged-action]))

(defn staged-params []
  (get-in @app-state [:simulation :staged-params] {}))

(defn set-staged-action!
  "Set the action being configured (before transaction starts)."
  [action-key]
  (swap! app-state assoc-in [:simulation :staged-action] action-key)
  (swap! app-state assoc-in [:simulation :staged-params] {}))

(defn clear-staged-action! []
  (swap! app-state assoc-in [:simulation :staged-action] nil)
  (swap! app-state assoc-in [:simulation :staged-params] {}))

(defn update-staged-param!
  "Update a single parameter for the staged action."
  [param-key value]
  (swap! app-state assoc-in [:simulation :staged-params param-key] value))

;; ==================== Tutorial Progress ====================
;; Tracks stage progression and tutorial completion in simulation mode

(defn tutorial-state []
  "Returns the current tutorial state."
  (get-in @app-state [:simulation :tutorial] {}))

(defn current-stage []
  "Returns the current tutorial stage (1-4)."
  (get-in @app-state [:simulation :tutorial :current-stage] 1))

(defn stage-successes []
  "Returns map of stage -> success count."
  (get-in @app-state [:simulation :tutorial :stage-successes] {}))

(defn tutorials-viewed []
  "Returns set of stage numbers whose tutorials have been viewed."
  (get-in @app-state [:simulation :tutorial :tutorials-viewed] #{}))

(defn show-tutorial? []
  "Returns true if tutorial modal should be shown."
  (get-in @app-state [:simulation :tutorial :show-tutorial?] false))

(defn tutorial-section-index []
  "Returns current section index within tutorial."
  (get-in @app-state [:simulation :tutorial :section-index] 0))

(defn set-current-stage! [stage]
  "Set the current tutorial stage."
  (swap! app-state assoc-in [:simulation :tutorial :current-stage] stage))

(defn set-show-tutorial! [show?]
  "Show or hide the tutorial modal."
  (swap! app-state assoc-in [:simulation :tutorial :show-tutorial?] show?))

(defn set-tutorial-section-index! [idx]
  "Set the current section index within the tutorial."
  (swap! app-state assoc-in [:simulation :tutorial :section-index] idx))

(defn mark-tutorial-viewed! [stage]
  "Mark a stage's tutorial as viewed."
  (swap! app-state update-in [:simulation :tutorial :tutorials-viewed]
         (fn [viewed] (conj (or viewed #{}) stage))))

(defn tutorial-viewed? [stage]
  "Check if a stage's tutorial has been viewed."
  (contains? (tutorials-viewed) stage))

(defn increment-stage-success! [stage]
  "Increment the success count for a stage."
  (swap! app-state update-in [:simulation :tutorial :stage-successes stage]
         (fn [count] (inc (or count 0)))))

(defn get-stage-success-count [stage]
  "Get the number of successful transactions for a stage."
  (get-in @app-state [:simulation :tutorial :stage-successes stage] 0))

(defn stage-mastered? [stage mastery-required]
  "Check if a stage has been mastered (enough successful transactions)."
  (>= (get-stage-success-count stage) mastery-required))

(defn advance-stage!
  "Advance to the next stage if current stage is mastered."
  [next-stage]
  (swap! app-state assoc-in [:simulation :tutorial :current-stage] next-stage)
  ;; Automatically show the new stage's tutorial
  (set-tutorial-section-index! 0)
  (set-show-tutorial! true))

(defn init-tutorial-state!
  "Initialize tutorial state for a new simulation or from server data."
  [& [server-data]]
  (let [default-state {:current-stage 1
                       :stage-successes {}
                       :tutorials-viewed #{}
                       :show-tutorial? true  ;; Show tutorial on first load
                       :section-index 0}
        state (if server-data
                (merge default-state server-data)
                default-state)]
    (swap! app-state assoc-in [:simulation :tutorial] state)))

(defn reset-tutorial-state!
  "Reset tutorial progress."
  []
  (swap! app-state assoc-in [:simulation :tutorial]
         {:current-stage 1
          :stage-successes {}
          :tutorials-viewed #{}
          :show-tutorial? true
          :section-index 0}))

;; ==================== Calculation Builder ====================
;; State for the interactive calculation builder UI

(defn calculation-schemas []
  "Get calculation schemas fetched from backend."
  (get-in @app-state [:calculation :schemas] {}))

(defn set-calculation-schemas! [schemas]
  "Store calculation schemas from backend."
  (swap! app-state assoc-in [:calculation :schemas] schemas))

(defn receivables-summary []
  "Get receivables summary for bad debt calculation."
  (get-in @app-state [:calculation :receivables-summary] {}))

(defn set-receivables-summary! [summary]
  "Store receivables summary from backend."
  (swap! app-state assoc-in [:calculation :receivables-summary] summary))

(defn calculation-inputs []
  "Get current calculation input values."
  (get-in @app-state [:calculation :inputs] {}))

(defn set-calculation-input! [input-key value]
  "Set a single calculation input value."
  (swap! app-state assoc-in [:calculation :inputs input-key] value))

(defn clear-calculation-inputs! []
  "Clear all calculation input values."
  (swap! app-state assoc-in [:calculation :inputs] {}))

(defn calculation-result []
  "Get the current calculation result."
  (get-in @app-state [:calculation :result]))

(defn set-calculation-result! [result]
  "Store a calculation result."
  (swap! app-state assoc-in [:calculation :result] result))

(defn clear-calculation-result! []
  "Clear the calculation result."
  (swap! app-state assoc-in [:calculation :result] nil))


;; ==================== Dual Fluency: Derived JE ====================
;; The journal entry derived live from the student's own assertions,
;; with per-line provenance. See DUAL-FLUENCY-DESIGN.md.

(defn derived-je []
  (get-in @app-state [:je-derive :result]))

(defn set-derived-je! [result]
  (swap! app-state assoc-in [:je-derive :result] result))

(defn state-fulfilment!
  "Keep the entry's stated fulfilment in step with the batch its goods
   came from. Naming a batch that made a forecast names that forecast,
   so the entry says `fulfills` without being asked twice; change the
   batch and it follows; name none and it goes. A promise the student
   chose to fulfill is never touched. -> true if the entry changed."
  [fulfilment]
  (let [cur     (get-in @app-state [:selected-assertions :fulfills])
        stated? (= "expects" (some-> (:action cur) name))
        want    (when fulfilment {:action "expects" :event (:event fulfilment)})]
    (cond
      (and want (or (nil? cur) (and stated? (not= (:event cur) (:event want)))))
      (do (swap! app-state assoc-in [:selected-assertions :fulfills] want) true)
      (and (nil? want) stated?)
      (do (swap! app-state update :selected-assertions dissoc :fulfills) true)
      :else false)))

(defn je-highlight []
  (get-in @app-state [:je-derive :highlight] #{}))

(defn set-je-highlight! [codes]
  (swap! app-state assoc-in [:je-derive :highlight] (set codes)))

;; ==================== The Guided Year ====================
;; Year 1 of the two-act arc: scripted days recorded as-asserted,
;; corridor gates auto-entered. :guided-day is the current server
;; payload; :guided-result the last submission (recorded/auto-entered).

(defn guided-day []
  (get-in @app-state [:guided :day]))

(defn set-guided-day! [payload]
  (swap! app-state assoc-in [:guided :day] payload))

(defn guided-result []
  (get-in @app-state [:guided :result]))

(defn set-guided-result! [result]
  (swap! app-state assoc-in [:guided :result] result))

(defn clear-guided-result! []
  (swap! app-state assoc-in [:guided :result] nil))

(defn set-current-level! [level]
  (swap! app-state assoc :current-level level))

;; ==================== Tutorial practice drill ====================
;; The sandbox between tutorial and ledger: after the reading + quiz,
;; students drill unledgered practice problems WITH complete feedback,
;; and must pass a round to unlock Year 1 recording at that level.
;; (In the books, errors persist; here, mistakes are free.)

(defn drill-state []
  (:drill @app-state))

(defn drill-active? []
  (boolean (get-in @app-state [:drill :active?])))

(defn start-drill!
  "Start a drill with a per-level config {:round-size N :pass-count M
   :streak-pass S} (see tutorials/drill-config). :entry-path records how
   the student got here — :tutorial (after the reading + quiz) or
   :test-out (challenged the drill directly from the level gate)."
  [level {:keys [round-size pass-count streak-pass]}
   & {:keys [entry-path] :or {entry-path :tutorial}}]
  (swap! app-state assoc :drill
         {:active? true :level level :attempted 0 :correct 0 :streak 0 :round 1
          :miss-streak 0 :miss-assertions {} :worked-example? false
          :round-size round-size :pass-count pass-count :streak-pass streak-pass
          :entry-path entry-path}))

(defn record-drill-result!
  "Count an answered drill problem. missing-assertions (a seq of assertion
   keywords the student omitted, on a miss) feeds stuck detection."
  [correct? & [missing-assertions]]
  (swap! app-state update :drill
         (fn [d]
           (when d
             (-> d
                 (update :attempted inc)
                 (update :correct (if correct? inc identity))
                 (update :streak (if correct? inc (constantly 0)))
                 (update :miss-streak (if correct? (constantly 0) inc))
                 (update :miss-assertions
                         (fn [freqs]
                           (if correct?
                             freqs
                             (reduce (fn [m a] (update m a (fnil inc 0)))
                                     freqs missing-assertions))))
                 ;; A pattern missed is owed until it is got right. The
                 ;; round cannot be passed while anything is owed, and
                 ;; the server serves owed patterns first.
                 (update :missed (fn [ms]
                                   (let [t (:template (:current-problem @app-state))]
                                     (if correct?
                                       (vec (remove #{t} (or ms [])))
                                       (vec (distinct (conj (or ms []) t))))))))))))

(defn drill-owed
  "Patterns missed this drill and not yet got right."
  []
  (seq (get-in @app-state [:drill :missed])))

(defn reset-drill-round! []
  (swap! app-state update :drill
         (fn [d]
           (when d
             (-> d
                 (assoc :attempted 0 :correct 0 :streak 0 :served []
                        :miss-streak 0 :miss-assertions {} :worked-example? false)
                 (update :round inc))))))

(defn set-drill-worked-example!
  "Mark the current drill problem as explained (worked example shown).
   An explained problem is forfeited: it can't be submitted and doesn't
   count toward the round — the ALEKS Explanation semantics."
  [shown?]
  (swap! app-state assoc-in [:drill :worked-example?] shown?))

(defn drill-worked-example? []
  (boolean (get-in @app-state [:drill :worked-example?])))

(defn resume-drill!
  "Pick a practice round back up where it stopped.

   The keys arrive from the server as the client stored them, so this is
   a restore rather than a re-derivation: attempted, correct, streak and
   -- the one that matters -- the patterns still owed. Anything missing
   from an older saved round falls back to a sane start."
  [drill]
  (swap! app-state assoc :drill
         (merge {:active? true :attempted 0 :correct 0 :streak 0 :round 1
                 :served [] :missed [] :miss-streak 0 :miss-assertions {}
                 :entry-path :tutorial :worked-example? false}
                ;; JSON gives back strings where keywords went in.
                (-> drill
                    (update :entry-path #(if % (keyword %) :tutorial))
                    (assoc :active? true)))))

(defn end-drill! []
  (swap! app-state assoc :drill nil))

;; ==================== Report Builder ====================
;; Students compose collects/includes/excludes reports over their own
;; engine-recorded events. Free preview, deliberate record.
;; See REPORT-BUILDER-DESIGN.md.

(def rb-default-composition
  {:include-types #{}
   :exclude-types #{}
   :unit-filter nil          ;; nil | "monetary" | "physical" (applies to receives)
   :date-from nil
   :date-to nil
   :op "sum"
   :aggregate-type "receives"
   :allowed-by ""
   :basis "declared"
   :category "revenue"
   :report-name ""})

(defn report-builder []
  (get @app-state :report-builder {}))

(defn show-report-builder? []
  (get-in @app-state [:report-builder :show?] false))

(defn set-show-report-builder! [show?]
  (swap! app-state assoc-in [:report-builder :show?] show?))

(defn rb-composition []
  (get-in @app-state [:report-builder :composition] rb-default-composition))

(defn rb-clear!
  "Reset the builder to a blank composition."
  []
  (swap! app-state update :report-builder assoc
         :composition rb-default-composition
         :preview nil
         :recorded nil
         :active-exemplar nil))

(defn rb-toggle-type!
  "Toggle an assertion type in the include or exclude set.
   group is :include-types or :exclude-types."
  [group atype]
  (swap! app-state update-in [:report-builder :composition]
         (fn [comp*]
           (let [comp* (or comp* rb-default-composition)
                 s (get comp* group #{})]
             (assoc comp* group
                    (if (contains? s atype) (disj s atype) (conj s atype))))))
  ;; Any edit to the composition invalidates the current preview
  (swap! app-state update :report-builder assoc :preview nil :recorded nil))

(defn rb-set-field!
  "Set a scalar composition field (op, aggregate-type, dates, etc.)."
  [field value]
  (swap! app-state update-in [:report-builder :composition]
         (fn [comp*] (assoc (or comp* rb-default-composition) field value)))
  (when-not (= field :report-name)
    (swap! app-state update :report-builder assoc :preview nil :recorded nil)))

(defn rb-load-composition!
  "Load a full composition (exemplar preset or copy)."
  [composition exemplar-key]
  (swap! app-state update :report-builder assoc
         :composition (merge rb-default-composition composition)
         :preview nil
         :recorded nil
         :active-exemplar exemplar-key))

(defn rb-active-exemplar []
  (get-in @app-state [:report-builder :active-exemplar]))

(defn rb-preview []
  (get-in @app-state [:report-builder :preview]))

(defn set-rb-preview! [preview]
  (swap! app-state update :report-builder assoc
         :preview preview :previewing? false))

(defn rb-previewing? []
  (get-in @app-state [:report-builder :previewing?] false))

(defn set-rb-previewing! [b]
  (swap! app-state assoc-in [:report-builder :previewing?] b))

(defn rb-recorded []
  (get-in @app-state [:report-builder :recorded]))

(defn set-rb-recorded! [r]
  (swap! app-state assoc-in [:report-builder :recorded] r))

(defn rb-my-reports []
  (get-in @app-state [:report-builder :my-reports] []))

(defn set-rb-my-reports! [reports]
  (swap! app-state assoc-in [:report-builder :my-reports] reports))

(defn rb-expanded-report []
  (get-in @app-state [:report-builder :expanded-report]))

(defn set-rb-expanded-report! [event-id]
  (swap! app-state assoc-in [:report-builder :expanded-report] event-id))

(defn rb-input-event-detail []
  (get-in @app-state [:report-builder :input-event-detail]))

(defn set-rb-input-event-detail! [detail]
  (swap! app-state assoc-in [:report-builder :input-event-detail] detail))

;; ==================== Tutorial Quiz Gating ====================
;; State for the tutorial reading + quiz flow that gates level access

(defn completed-tutorials []
  "Returns set of completed tutorial level numbers."
  (:completed-tutorials @app-state #{}))

(defn tutorial-completed? [level]
  "Check if a specific level's tutorial has been completed."
  (contains? (:completed-tutorials @app-state #{}) level))

(defn tutorial-quiz-state []
  "Returns the current tutorial-quiz state map."
  (:tutorial-quiz @app-state))

(defn tutorial-quiz-active? []
  "Returns true if the tutorial-quiz overlay is active."
  (get-in @app-state [:tutorial-quiz :active?] false))

(defn tutorial-quiz-phase []
  "Returns the current phase: :reading, :quiz, :results, or :retry."
  (get-in @app-state [:tutorial-quiz :phase] :reading))

(defn tutorial-quiz-level []
  "Returns the level of the active tutorial quiz."
  (get-in @app-state [:tutorial-quiz :level]))

(defn tutorial-quiz-section-index []
  "Returns the current section index in the reader."
  (get-in @app-state [:tutorial-quiz :section-index] 0))

(defn tutorial-quiz-answers []
  "Returns map of question-id -> selected choice index."
  (get-in @app-state [:tutorial-quiz :quiz-answers] {}))

(defn tutorial-quiz-results []
  "Returns the quiz results: vector of {:question :correct? :user-answer :correct-answer :explanation}."
  (get-in @app-state [:tutorial-quiz :quiz-results]))

(defn tutorial-quiz-missed []
  "Returns vector of missed question data for retry."
  (get-in @app-state [:tutorial-quiz :missed-questions] []))

(defn tutorial-quiz-retry? []
  "Returns true if we're in a retry round."
  (get-in @app-state [:tutorial-quiz :retry-round] false))

(defn tutorial-quiz-review-only? []
  "Returns true if the tutorial is open for review (no quiz required)."
  (get-in @app-state [:tutorial-quiz :review-only?] false))

(defn start-tutorial-quiz!
  "Open the tutorial-quiz flow for a given level. :section opens the
   reading at a specific section (stuck-detection deep link)."
  [level & {:keys [review-only? section] :or {review-only? false section 0}}]
  (swap! app-state assoc :tutorial-quiz
         {:active? true
          :level level
          :phase :reading
          :section-index section
          :quiz-answers {}
          :quiz-results nil
          :missed-questions []
          :retry-round false
          :review-only? review-only?}))

(defn set-tutorial-quiz-section! [idx]
  "Set the current reading section index."
  (swap! app-state assoc-in [:tutorial-quiz :section-index] idx))

(defn advance-to-quiz!
  "Move from reading phase to quiz phase."
  []
  (swap! app-state assoc-in [:tutorial-quiz :phase] :quiz)
  (swap! app-state assoc-in [:tutorial-quiz :quiz-answers] {}))

(defn back-to-reading!
  "From the quiz back to the reading, at its last section: the student
   wants to look something up before answering."
  [last-index]
  (swap! app-state update :tutorial-quiz assoc
         :phase :reading :section-index (max 0 last-index) :quiz-answers {}))

(defn set-quiz-answer! [question-id choice-idx]
  "Record the user's answer for a quiz question."
  (swap! app-state assoc-in [:tutorial-quiz :quiz-answers question-id] choice-idx))

(defn set-quiz-results! [results missed]
  "Set quiz results and missed questions. Moves to :results phase."
  (swap! app-state assoc-in [:tutorial-quiz :quiz-results] results)
  (swap! app-state assoc-in [:tutorial-quiz :missed-questions] missed)
  (swap! app-state assoc-in [:tutorial-quiz :phase] :results))

(defn start-retry-round! []
  "Start a retry round with only the missed questions."
  (swap! app-state assoc-in [:tutorial-quiz :phase] :quiz)
  (swap! app-state assoc-in [:tutorial-quiz :quiz-answers] {})
  (swap! app-state assoc-in [:tutorial-quiz :quiz-results] nil)
  (swap! app-state assoc-in [:tutorial-quiz :retry-round] true))

(defn mark-tutorial-completed-local! [level]
  "Add a level to the local completed-tutorials set."
  (swap! app-state update :completed-tutorials (fn [s] (conj (or s #{}) level))))

(defn close-tutorial-quiz! []
  "Close the tutorial-quiz overlay and reset its state."
  (swap! app-state assoc :tutorial-quiz
         {:active? false
          :level nil
          :phase :reading
          :section-index 0
          :quiz-answers {}
          :quiz-results nil
          :missed-questions []
          :retry-round false
          :review-only? false}))
