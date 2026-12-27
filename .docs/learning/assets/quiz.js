/**
 * Interactive quiz component for Audio-Lifelog lessons.
 * Provides immediate feedback on selection without giveaways.
 */
document.addEventListener("DOMContentLoaded", () => {
  const questions = document.querySelectorAll(".quiz-question");

  questions.forEach((q) => {
    const options = q.querySelectorAll(".quiz-option");
    const feedback = q.querySelector(".quiz-feedback");

    options.forEach((opt) => {
      opt.addEventListener("click", () => {
        if (opt.classList.contains("disabled")) return;

        // Lock all options for this question
        options.forEach((o) => o.classList.add("disabled"));

        const isCorrect = opt.getAttribute("data-correct") === "true";

        if (isCorrect) {
          opt.classList.add("correct");
          feedback.classList.add("visible", "success");
          feedback.innerHTML = `<strong>Correct:</strong> ${feedback.getAttribute("data-explanation")}`;
        } else {
          opt.classList.add("incorrect");
          // Also highlight correct answer
          options.forEach((o) => {
            if (o.getAttribute("data-correct") === "true") {
              o.classList.add("correct");
            }
          });
          feedback.classList.add("visible", "failure");
          feedback.innerHTML = `<strong>Not quite:</strong> ${feedback.getAttribute("data-explanation")}`;
        }
      });
    });
  });
});
