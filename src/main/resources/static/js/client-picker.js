/*
 * The client picker on the add and edit repair forms: one search box over the list of clients.
 *
 * Markup, inside an element carrying data-client-picker: a hidden input holding the chosen client's
 * id (the only thing posted), a text input with role="combobox", and a ul with role="listbox" whose
 * role="option" items carry data-id, data-name and data-digits (dto/ClientOption). A status element
 * is named by the text input's aria-describedby.
 *
 * What keeps a repair off the wrong record:
 *   - only a click, or Enter on an entry reached with the arrows, changes the choice;
 *   - typing, clearing, Escape, Tab and clicking away never do, and closing the list puts the chosen
 *     client's label back in the box (or empties it when nothing is chosen);
 *   - Enter in the box never saves the form.
 *
 * Checked by src/test/js/client-picker-test.html, which is opened in a browser.
 */
(function () {
    'use strict';

    // The digits of a query that is only a phone number, with +63 read as 0; '' for anything else.
    function phoneDigits(text) {
        if (!/^[0-9+()\-\s.]+$/.test(text)) return '';
        return text.replace(/^\s*\+\s*63[\s\-]*0?/, '0').replace(/\D/g, '');
    }

    function matches(option, query) {
        var name = (option.getAttribute('data-name') || '').toLowerCase();
        var digits = option.getAttribute('data-digits') || '';
        var text = query.toLowerCase();

        function has(part) {
            var number = phoneDigits(part);
            return name.indexOf(part) !== -1 || (number !== '' && digits.indexOf(number) !== -1);
        }

        // A whole number is matched as one run of digits. Anything else word by word, so
        // "nami 2222" picks one of two records under the same name.
        return phoneDigits(text) !== '' ? has(text) : text.split(/\s+/).every(has);
    }

    function attach(root) {
        var hidden = root.querySelector('input[type="hidden"]');
        var input = root.querySelector('[role="combobox"]');
        var list = root.querySelector('[role="listbox"]');
        var status = input && document.getElementById(input.getAttribute('aria-describedby'));
        if (!hidden || !input || !list || !status) return;

        var options = Array.prototype.slice.call(list.querySelectorAll('[role="option"]'));
        var typed = false;  // whether the text in the box is a search rather than the chosen label
        var active = null;  // the entry the arrow keys are on

        function chosen() {
            return options.filter(function (o) { return o.getAttribute('data-id') === hidden.value; })[0] || null;
        }

        function isOpen() {
            return !list.hidden;
        }

        function note(text) {
            var item = document.createElement('li');
            item.setAttribute('role', 'presentation');
            item.className = 'rf-picker-note';
            item.textContent = text;
            return item;
        }

        function highlight(option) {
            if (active) active.classList.remove('is-active');
            active = option;
            if (option) {
                option.classList.add('is-active');
                input.setAttribute('aria-activedescendant', option.id);
                option.scrollIntoView({block: 'nearest'});
            } else {
                input.removeAttribute('aria-activedescendant');
            }
        }

        // Fills the list for what has been typed. Nothing is highlighted afterwards, even when one
        // entry matches: Enter does nothing until the arrows have moved onto one.
        function render() {
            var query = typed ? input.value.trim() : '';
            var current = chosen();
            var shown = query === '' ? options : options.filter(function (o) { return matches(o, query); });

            highlight(null);
            while (list.firstChild) list.removeChild(list.firstChild);
            // A note, not an entry, so the arrows go straight to what was searched for.
            if (current && shown.indexOf(current) === -1) {
                list.appendChild(note('Current choice (does not match): ' + current.textContent));
            }
            options.forEach(function (o) {
                o.hidden = shown.indexOf(o) === -1;
                o.setAttribute('aria-selected', o === current ? 'true' : 'false');
                list.appendChild(o);
            });
            if (shown.length === 0) {
                list.appendChild(note(query === '' ? 'There are no clients yet' : 'No client matches'));
            }

            var message = [];
            if (query !== '') {
                message.push(shown.length === 0
                    ? 'No client matches "' + query + '". Clear the box to see everyone.'
                    : shown.length + ' of ' + options.length + (shown.length === 1 ? ' clients matches.' : ' clients match.'));
            }
            if (typed && current) message.push('Still selected: ' + current.textContent);
            status.textContent = message.join(' ');
        }

        function open() {
            if (isOpen()) return;
            render();
            list.hidden = false;
            input.setAttribute('aria-expanded', 'true');
            var current = chosen();
            list.scrollTop = current && !typed ? current.offsetTop : 0;
        }

        function close() {
            typed = false;
            highlight(null);
            list.hidden = true;
            input.setAttribute('aria-expanded', 'false');
            var current = chosen();
            // A choice the list cannot show would be posted unseen, so it is dropped.
            if (!current) hidden.value = '';
            input.value = current ? current.textContent : '';
            input.title = input.value;
            // The box is one line: where the label is cut off, it is repeated whole underneath.
            status.textContent = current && input.scrollWidth > input.clientWidth
                ? 'Selected: ' + current.textContent : '';
        }

        function pick(option) {
            hidden.value = option.getAttribute('data-id');
            close();
        }

        function move(step) {
            open();
            var shown = options.filter(function (o) { return !o.hidden; });
            if (shown.length === 0) return;
            var at = shown.indexOf(active);
            // With nothing typed or highlighted yet, the arrows start from the current client.
            if (at === -1 && !typed) at = shown.indexOf(chosen());
            var next = at === -1
                ? (step > 0 ? 0 : shown.length - 1)
                : Math.max(0, Math.min(shown.length - 1, at + step));
            highlight(shown[next]);
        }

        input.addEventListener('focus', function () {
            input.select();
            open();
        });
        input.addEventListener('click', function () {
            // Typing must replace the label, not add to it.
            if (!typed) input.select();
            open();
        });
        input.addEventListener('input', function () {
            typed = true;
            if (isOpen()) render(); else open();
        });
        input.addEventListener('keydown', function (event) {
            if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
                event.preventDefault();
                move(event.key === 'ArrowDown' ? 1 : -1);
            } else if (event.key === 'Enter') {
                // The box sits inside the repair form, where Enter would save it.
                event.preventDefault();
                if (active) pick(active);
            } else if (event.key === 'Escape') {
                event.preventDefault();
                if (isOpen()) {
                    close();
                    input.select();
                }
            } else if (event.key === 'Tab') {
                close();
            }
        });

        // Keeps focus in the box while an entry is clicked or the list's scrollbar is dragged.
        list.addEventListener('mousedown', function (event) { event.preventDefault(); });
        list.addEventListener('click', function (event) {
            var option = event.target.closest('[role="option"]');
            if (option) pick(option);
        });

        // Focus moving to another control closes the list. Focus going nowhere does not: that is
        // what dismissing a phone's keyboard does, and the list should survive it.
        root.addEventListener('focusout', function (event) {
            if (event.relatedTarget && !root.contains(event.relatedTarget)) close();
        });
        document.addEventListener('click', function (event) {
            if (!root.contains(event.target)) close();
        });
        // Going back to this page can restore the hidden value after the script has run.
        window.addEventListener('pageshow', close);

        close();
    }

    window.RnpcClientPicker = { attach: attach };
    Array.prototype.forEach.call(document.querySelectorAll('[data-client-picker]'), attach);
})();
