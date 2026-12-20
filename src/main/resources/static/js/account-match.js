/*
 * Offers, on the walk-in ticket form and the admin booking form, to link the new job to a customer
 * account that already has the typed number (fragments/account-match.html). Nothing is ticked until
 * staff tick it, and any change to the number throws the offer, and the tick, away. The server
 * checks the match again on submit.
 */
(function () {
    'use strict';

    function attach(box) {
        var input = document.getElementById(box.dataset.numberInput);
        if (!input) {
            return;
        }
        var intro = box.querySelector('[data-account-intro]');
        var list = box.querySelector('[data-account-list]');
        var note = box.querySelector('[data-account-note]');
        var row = box.querySelector('template');
        // The tick the form came back with after an error. It belongs to that number only.
        var chosen = box.dataset.chosen || '';
        var lastDigits = null;
        var timer = null;
        var latest = 0;

        function clear() {
            list.textContent = '';
            box.hidden = true;
        }

        function show(accounts) {
            clear();
            if (!accounts.length) {
                return;
            }
            intro.textContent = accounts.length === 1 ? box.dataset.one : box.dataset.many;
            accounts.forEach(function (account) {
                var item = row.content.cloneNode(true);
                var check = item.querySelector('input');
                check.value = account.id;
                check.checked = String(account.id) === chosen;
                item.querySelector('[data-name]').textContent = account.name;
                item.querySelector('[data-email]').textContent = account.email;
                list.appendChild(item);
            });
            note.hidden = false;
            box.hidden = false;
        }

        function failed() {
            clear();
            intro.textContent = box.dataset.failed;
            note.hidden = true;
            box.hidden = false;
        }

        function check() {
            var digits = input.value.replace(/\D/g, '');
            if (digits === lastDigits) {
                return;
            }
            if (lastDigits !== null) {
                chosen = '';
            }
            lastDigits = digits;
            clear();
            clearTimeout(timer);
            var mine = ++latest;
            if (digits.length < 7) {
                return;
            }
            timer = setTimeout(function () {
                fetch(box.dataset.url, {
                    method: 'POST',
                    headers: { 'X-Requested-With': 'XMLHttpRequest' },
                    body: new URLSearchParams({ number: input.value })
                }).then(function (response) {
                    if (!response.ok) {
                        throw new Error(response.status);
                    }
                    return response.json();
                }).then(function (accounts) {
                    if (mine === latest) {
                        show(accounts);
                    }
                }).catch(function () {
                    if (mine === latest) {
                        failed();
                    }
                });
            }, 350);
        }

        // One account at most.
        list.addEventListener('change', function (event) {
            if (event.target.checked) {
                Array.prototype.forEach.call(list.querySelectorAll('input'), function (other) {
                    other.checked = other === event.target;
                });
            }
        });

        // Registered after phone-format.js has reformatted the value, as that script is included first.
        input.addEventListener('input', check);
        input.addEventListener('change', check);
        check();
    }

    function attachAll() {
        Array.prototype.forEach.call(document.querySelectorAll('[data-account-match]'), attach);
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', attachAll);
    } else {
        attachAll();
    }
})();
