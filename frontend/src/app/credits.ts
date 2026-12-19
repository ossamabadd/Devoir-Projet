import { Component, DestroyRef, inject, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { FormsModule } from '@angular/forms';
import { DatePipe } from '@angular/common';
import { catchError, exhaustMap, forkJoin, of, Subject, switchMap, timer } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { advisor } from './auth';
import { amount } from './bank';
import { Icon } from './icons';

interface Loan {
  reference: string;
  applicant: string;
  amount: number;
  months: number;
  channel: 'ANGULAR' | 'TELEGRAM';
  status: 'EN_ATTENTE' | 'ACCEPTEE' | 'REFUSEE';
  reason: string | null;
  submittedAt: string;
  decidedAt: string | null;
  advisor: string | null;
}
interface Summary { pending: number; accepted: number; refused: number; averageSeconds: number | null }
interface Pairing { code: string; expiresAt: string }

@Component({
  imports: [FormsModule, Icon, DatePipe],
  templateUrl: './credits.html',
})
export class Credits {
  readonly advisor = advisor();
  readonly amount = amount;
  readonly labels = { EN_ATTENTE: 'En attente', ACCEPTEE: 'Acceptée', REFUSEE: 'Refusée' };
  readonly loans = signal<Loan[]>([]);
  readonly summary = signal<Summary | null>(null);
  readonly linked = signal(false);
  readonly pairing = signal<Pairing | null>(null);
  readonly selected = signal<Loan | null>(null);
  readonly view = signal<'list' | 'edit' | 'confirm' | 'link'>('list');
  readonly error = signal('');
  readonly notice = signal('');
  readonly busy = signal(false);
  readonly loading = signal(true);
  readonly offline = signal(false);
  readonly duration = (seconds: number | null) => {
    if (seconds === null) return '—';
    if (seconds < 60) return Math.round(seconds) + ' s';
    if (seconds < 3600) return Math.round(seconds / 60) + ' min';
    return (seconds / 3600).toLocaleString('fr-FR', { maximumFractionDigits: 1 }) + ' h';
  };
  value: number | null = null;
  months: number | null = null;
  reason = '';
  from = '';
  to = '';
  private readonly api = inject(HttpClient);
  private readonly refresh = new Subject<void>();
  private readonly base = '/api/credit';

  constructor() {
    this.refresh.pipe(switchMap(() => timer(0, 4000).pipe(exhaustMap(() => {
      const params: Record<string, string> = {};
      if (this.from) params['from'] = this.from;
      if (this.to) params['to'] = this.to;
      return forkJoin({
        rows: this.api.get<Loan[]>(this.base, { params }),
        stats: this.advisor ? this.api.get<Summary>(this.base + '/dashboard', { params }) : of(null),
        link: this.advisor ? of(null) : this.api.get<{ linked: boolean }>(this.base + '/telegram'),
      }).pipe(catchError(() => of(null)));
    }))), takeUntilDestroyed(inject(DestroyRef))).subscribe(data => {
      this.loading.set(false);
      this.offline.set(!data);
      if (!data) return;
      this.loans.set(data.rows);
      this.summary.set(data.stats);
      this.linked.set(!!data.link?.linked);
      if (data.link?.linked) this.pairing.set(null);
      const code = this.pairing();
      if (code && Date.parse(code.expiresAt) <= Date.now()) this.pairing.set(null);
      if (this.selected()) this.selected.set(data.rows.find(l => l.reference === this.selected()?.reference) ?? null);
    });
    this.refresh.next();
  }

  filter() {
    if (this.from && this.to && this.from > this.to) return;
    this.selected.set(null);
    this.refresh.next();
  }

  show(view: 'edit' | 'link' | 'list' | 'confirm') {
    this.view.set(view);
    this.error.set('');
    this.notice.set('');
    this.selected.set(null);
  }

  valid() {
    return this.value !== null && this.value > 0 && this.value <= 999999999999.99 &&
      /^\d+(\.\d{1,2})?$/.test(String(this.value)) && this.months !== null &&
      Number.isInteger(this.months) && this.months >= 1 && this.months <= 360;
  }

  submit() {
    if (this.busy() || !this.valid() || this.view() !== 'confirm') return;
    this.busy.set(true);
    this.api.post<Loan>(this.base, { amount: this.value, months: this.months }).subscribe({
      next: row => {
        this.value = this.months = null;
        this.show('list');
        this.done('Demande enregistrée · ' + row.reference);
      }, error: () => this.fail('Dépôt non confirmé. Vérifiez vos demandes avant de réessayer.'),
    });
  }

  decide(row: Loan, status: 'ACCEPTEE' | 'REFUSEE') {
    if (!this.reason.trim() || this.busy()) return;
    this.busy.set(true);
    this.api.post<Loan>(this.base + '/' + row.reference + '/decision', { status, reason: this.reason.trim() })
      .subscribe({ next: () => {
        this.selected.set(null);
        this.done('Décision enregistrée · ' + this.labels[status]);
      }, error: e => this.fail(e.status === 409 ? 'Cette demande a déjà été traitée.' : 'Décision non enregistrée.') });
  }

  pair() {
    this.busy.set(true);
    this.api.post<Pairing>(this.base + '/telegram', {}).subscribe({
      next: code => { this.pairing.set(code); this.done(''); },
      error: () => this.fail('Impossible de générer le code.'),
    });
  }

  unlink() {
    this.busy.set(true);
    this.api.delete(this.base + '/telegram').subscribe({
      next: () => { this.linked.set(false); this.pairing.set(null); this.done('Association supprimée.'); },
      error: () => this.fail('Impossible de supprimer l’association.'),
    });
  }

  private done(message: string) {
    this.busy.set(false);
    this.error.set('');
    this.notice.set(message);
    this.refresh.next();
  }

  private fail(message: string) {
    this.busy.set(false);
    this.error.set(message);
    this.refresh.next();
  }
}
